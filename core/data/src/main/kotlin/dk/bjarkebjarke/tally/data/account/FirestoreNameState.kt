package dk.bjarkebjarke.tally.data.account

import com.google.firebase.FirebaseException
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import dk.bjarkebjarke.tally.data.household.stringOrNull
import dk.bjarkebjarke.tally.data.household.usersDoc
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.start.NameState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The name gate's source (AUTH-12, P9) over Firestore (M1-39.1): whether `users/{uid}` of the user Firebase Auth has
 * signed in holds a name, on [session]'s instance, followed live, so a name saveName queued counts at once, offline
 * too. No doc, signed out or a failed listener: no name (the gate's safe side, StartViewModel). With nothing cached
 * for the doc it waits briefly for the server, then goes on with no name (M1-39.5).
 *
 * With no doc the account can be one that was deleted on another phone, and a name saved now would put a users doc back
 * that nobody can sign in to delete. So Firebase is asked about the account first ([reload]), which signs the phone out
 * when it is gone (M2-315.1). The deletion takes the doc before the account (PLAN 3.1), so it is asked once more after
 * [ASK_AGAIN_MS]. With no answer the gate goes on with no name.
 */
class FirestoreNameState internal constructor(
    private val session: FirestoreSession,
    private val auth: FirebaseAuth,
    private val reload: suspend (FirebaseUser) -> Unit,
) : NameState {
    constructor(session: FirestoreSession, auth: FirebaseAuth) : this(session, auth, { it.reload().await() })

    /** The app's name state: on the default Firebase app's Auth, the session's. */
    constructor(session: FirestoreSession) : this(session, FirebaseAuth.getInstance())

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun saved(): Flow<Boolean> =
        usersDoc(session, auth) { _, doc -> doc }
            .transformLatest { doc ->
                if (doc == null || doc.exists()) {
                    emit(doc?.stringOrNull(NAME) != null)
                } else {
                    askAboutTheAccount()
                    emit(false)
                    delay(ASK_AGAIN_MS)
                    askAboutTheAccount()
                }
            }.distinctUntilChanged()

    private suspend fun askAboutTheAccount() {
        val user = auth.currentUser ?: return
        try {
            withTimeoutOrNull(ASK_MS) { reload(user) }
        } catch (expected: FirebaseException) {
            // The account is gone, and Firebase has signed the phone out; or there is no connection.
        }
    }

    private companion object {
        /** How long the name step waits for an answer about the account. */
        const val ASK_MS = 3_000L

        /** Well over what a deletion needs from the users doc to the account. */
        const val ASK_AGAIN_MS = 5_000L
    }
}
