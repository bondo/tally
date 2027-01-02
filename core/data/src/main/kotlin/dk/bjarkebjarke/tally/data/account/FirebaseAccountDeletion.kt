package dk.bjarkebjarke.tally.data.account

import com.google.firebase.FirebaseException
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.FirebaseTooManyRequestsException
import com.google.firebase.auth.AuthCredential
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseAuthMultiFactorException
import com.google.firebase.auth.FirebaseAuthRecentLoginRequiredException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.MultiFactorResolver
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Source
import com.google.firebase.firestore.TransactionOptions
import dk.bjarkebjarke.tally.data.household.HOUSEHOLDS
import dk.bjarkebjarke.tally.data.household.started
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.data.session.PendingSecondFactor
import dk.bjarkebjarke.tally.data.session.startedWithRoom
import dk.bjarkebjarke.tally.data.session.transaction
import dk.bjarkebjarke.tally.domain.account.AccountDeletion
import dk.bjarkebjarke.tally.domain.account.DeletionAnswer
import kotlinx.coroutines.tasks.await

/**
 * [AccountDeletion] over Firebase Auth and Firestore (AUTH-04, PLAN 3.1 Account deletion; M1-32.3): the Google recent
 * sign-in, the server read of a household's members, the delete of `users/{uid}` and of the Auth user; the list calls
 * are [lists]' (M2-40, M2-24), on the same Auth and session. Auth is the app's, Firestore is [session]'s instance.
 * Nothing here throws but `CancellationException`.
 */
class FirebaseAccountDeletion internal constructor(
    private val auth: FirebaseAuth,
    private val session: FirestoreSession,
    private val pending: PendingSecondFactor,
    private val reauthenticateCall: suspend (user: FirebaseUser, credential: AuthCredential) -> Unit,
) : AccountDeletion {
    private val lists = FirestoreAccountLists(session, auth, { _, _ -> }, {})

    constructor(
        auth: FirebaseAuth,
        session: FirestoreSession,
        pending: PendingSecondFactor = PendingSecondFactor(),
    ) : this(auth, session, pending, { user, credential -> user.reauthenticate(credential).await() })

    /** The app's deletion: on the default Firebase app's Auth, the session's. */
    constructor(
        session: FirestoreSession,
        pending: PendingSecondFactor,
    ) : this(FirebaseAuth.getInstance(), session, pending)

    /** An empty token is [DeletionAnswer.Failed] (Firebase's credential throws on it); so is nobody signed in. */
    override suspend fun reauthenticateWithGoogle(idToken: String): DeletionAnswer {
        pending.resolver = null
        val user = auth.currentUser
        if (idToken.isEmpty() || user == null) return DeletionAnswer.Failed
        return answer(onSecondFactor = { pending.resolver = it }) {
            reauthenticateCall(user, GoogleAuthProvider.getCredential(idToken, null))
        }
    }

    /**
     * The members read from the server, which the rules allow a member of the live household (PLAN 3.1 Reads); two
     * documents are enough to tell whether one is not [uid]. Null when the read failed, or was not made for want of
     * room on the phone, where Firestore stores what it reads (M2-372.3.1).
     */
    override suspend fun hasOtherMembers(
        uid: String,
        householdId: String,
    ): Boolean? =
        try {
            val members =
                session.startedWithRoom {
                    session
                        .firestore()
                        .collection(
                            "$HOUSEHOLDS/$householdId/members",
                        ).limit(2)
                        .get(Source.SERVER)
                }
            members.await().documents.any { it.id != uid }
        } catch (expected: FirebaseFirestoreException) {
            null
        }

    override suspend fun anonymiseOwnItems(
        uid: String,
        householdId: String,
    ) = lists.anonymiseOwnItems(uid, householdId)

    override suspend fun deleteOwnLists(uid: String) = lists.deleteOwnLists(uid)

    /**
     * A write-only transaction with one attempt, for the signed-in [uid] only, not a plain delete: Firestore queues a
     * write when it has no connection and sends it later, so its await would hang, while a transaction is a call to the
     * server that fails and queues nothing (DeleteAccountEmulatorTest, on a Firestore that reaches no server). The
     * rules allow it with `householdId` null or no doc, so a run again after a crash repeats it (P7).
     */
    override suspend fun deleteUserDoc(uid: String): Boolean {
        if (auth.currentUser?.uid != uid) return false
        return try {
            started {
                val db = session.firestore()
                val doc = db.document("users/$uid") // inside started: a terminated instance throws
                db.transaction(ONE_ATTEMPT) { it.delete(doc) }
            }.await()
            true
        } catch (expected: FirebaseFirestoreException) {
            false
        }
    }

    /** Firebase signs the phone out with the Auth user; [DeletionAnswer.RecentSignInRequired]: the sign-in is old. */
    override suspend fun deleteAuthUser(): DeletionAnswer {
        val user = auth.currentUser ?: return DeletionAnswer.Failed
        return answer { user.delete().await() }
    }

    private companion object {
        val ONE_ATTEMPT: TransactionOptions = TransactionOptions.Builder().setMaxAttempts(1).build()
    }
}

/** [call]'s outcome as a [DeletionAnswer]: [DeletionAnswer.Done] when it returns. */
private suspend fun answer(
    onSecondFactor: (MultiFactorResolver) -> Unit = {},
    call: suspend () -> Unit,
): DeletionAnswer =
    try {
        call()
        DeletionAnswer.Done
    } catch (expected: FirebaseAuthMultiFactorException) {
        onSecondFactor(expected.resolver)
        DeletionAnswer.SecondFactorRequired
    } catch (expected: FirebaseException) {
        deletionAnswer(expected)
    }

/**
 * Firebase's exception as a [DeletionAnswer]: a credential of another account than the signed-in one is
 * `ERROR_USER_MISMATCH` ([DeletionAnswer.Refused], whatever class Firebase throws it as), the delete of a user whose
 * last sign-in is not recent is [FirebaseAuthRecentLoginRequiredException]. Anything else (an expired token, a
 * disabled account) is [DeletionAnswer.Failed].
 */
internal fun deletionAnswer(failure: FirebaseException): DeletionAnswer =
    when {
        failure is FirebaseAuthRecentLoginRequiredException -> DeletionAnswer.RecentSignInRequired
        failure is FirebaseAuthException && failure.errorCode == "ERROR_USER_MISMATCH" -> DeletionAnswer.Refused
        failure is FirebaseNetworkException -> DeletionAnswer.NoConnection
        failure is FirebaseTooManyRequestsException -> DeletionAnswer.TooManyAttempts
        else -> DeletionAnswer.Failed
    }
