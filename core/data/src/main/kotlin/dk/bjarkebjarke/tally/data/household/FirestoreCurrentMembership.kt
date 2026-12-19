package dk.bjarkebjarke.tally.data.household

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.EventListener
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.ListenerRegistration
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.household.CurrentMembership
import dk.bjarkebjarke.tally.domain.household.CurrentUser
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.filterNot
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach

/**
 * [CurrentMembership] over Firestore (M1-19.3): a snapshot listener on `users/{uid}` of the user Firebase Auth has
 * signed in, on [session]'s instance, as `householdId` (HH-01). Another user's sign-in follows that user's doc; signed
 * out, or when the listener fails (a sign-out terminated the instance, the rules refuse), the flow gives null.
 */
class FirestoreCurrentMembership(
    private val session: FirestoreSession,
    private val auth: FirebaseAuth,
) : CurrentMembership {
    /** The app's membership (M1-19.3): on the default Firebase app's Auth, the session's. */
    constructor(session: FirestoreSession) : this(session, FirebaseAuth.getInstance())

    override fun current(): Flow<CurrentUser?> =
        usersDoc(session, auth) { uid, doc -> CurrentUser(uid, doc.stringOrNull(HOUSEHOLD_ID)) }
}

/**
 * `users/{uid}` of the user [auth] has signed in, on [session]'s instance, as [read] makes it (also a doc that does not
 * exist): another user's sign-in follows that user's doc; null while signed out and once the listener fails (a sign-out
 * terminated the instance, the rules refuse). A doc nothing is cached for yet waits for the server. Shared by
 * [FirestoreCurrentMembership], [dk.bjarkebjarke.tally.data.account.FirestoreNameState] (M1-39.1) and the saved name
 * of [dk.bjarkebjarke.tally.data.account.FirestoreProfileRepository] (M1-39.4).
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun <T : Any> usersDoc(
    session: FirestoreSession,
    auth: FirebaseAuth,
    read: (uid: String, doc: DocumentSnapshot) -> T,
): Flow<T?> =
    signedInUids(auth).flatMapLatest { uid ->
        if (uid == null) {
            flowOf(null)
        } else {
            document(session, uid)
                .filterNot { !it.exists() && it.metadata.isFromCache } // nothing cached yet: wait for the server
                .map<DocumentSnapshot, T?> { read(uid, it) }
                .catch { error -> if (error is FirebaseFirestoreException) emit(null) else throw error }
        }
    }

/**
 * The string in [field], or null when it is missing or holds another type: a stored doc of a shape no build wrote must
 * read as a missing field (M2-60), where `getString` throws.
 */
internal fun DocumentSnapshot.stringOrNull(field: String): String? = get(field) as? String

/** As [stringOrNull], for a Boolean. */
internal fun DocumentSnapshot.booleanOrNull(field: String): Boolean? = get(field) as? Boolean

private fun signedInUids(auth: FirebaseAuth): Flow<String?> =
    callbackFlow {
        val listener = FirebaseAuth.AuthStateListener { trySend(it.currentUser?.uid) }
        auth.addAuthStateListener(listener)
        awaitClose { auth.removeAuthStateListener(listener) }
    }.conflate()

/** The doc's latest snapshot; a registration on the instance a sign-out terminated ends the flow with an error. */
private fun document(
    session: FirestoreSession,
    uid: String,
): Flow<DocumentSnapshot> =
    callbackFlow {
        val listener =
            EventListener<DocumentSnapshot> { snapshot, error ->
                if (error != null) {
                    close(error)
                } else if (snapshot != null) {
                    trySend(snapshot)
                }
            }
        val registration: ListenerRegistration? =
            try {
                session.firestore().document("users/$uid").addSnapshotListener(listener)
            } catch (expected: IllegalStateException) {
                null
            }
        if (registration == null) {
            close(FirebaseFirestoreException("not listening", FirebaseFirestoreException.Code.ABORTED))
        }
        awaitClose { registration?.remove() }
    }.conflate()

/**
 * [this] with a snapshot that [isCachedAbsence] marks (a doc the phone's cache holds as not existing) held back for
 * [afterMs]: a later snapshot (the server's answer) replaces it, and once the wait is over it is emitted
 * (M1-39.5, #609).
 */
internal fun <S> Flow<S>.settleCachedAbsence(
    isCachedAbsence: (S) -> Boolean,
    afterMs: Long,
): Flow<S> {
    require(afterMs >= 0)
    return onEach { isCachedAbsence(it) } // stub: the test comes first
}
