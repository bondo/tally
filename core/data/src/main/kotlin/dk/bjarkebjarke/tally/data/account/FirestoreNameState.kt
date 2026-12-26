package dk.bjarkebjarke.tally.data.account

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import dk.bjarkebjarke.tally.data.household.stringOrNull
import dk.bjarkebjarke.tally.data.household.usersDoc
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.start.NameState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.tasks.await

/**
 * The name gate's source (AUTH-12, P9) over Firestore (M1-39.1): whether `users/{uid}` of the user Firebase Auth has
 * signed in holds a name, on [session]'s instance, followed live, so a name saveName queued counts at once, offline
 * too. No doc, signed out or a failed listener: no name (the gate's safe side, StartViewModel). With nothing cached
 * for the doc it waits briefly for the server, then goes on with no name (M1-39.5).
 *
 * With no doc the account can be one that was deleted on another phone, and a name saved now would put a users doc back
 * that nobody can sign in to delete. So Firebase is asked about the account first ([reload]), which signs the phone out
 * when it is gone (M2-315.1). The deletion takes the doc before the account (PLAN 3.1), so it is asked once more after
 * [ASK_AGAIN_MS]. With no answer within [ASK_MS] the gate goes on with no name: with nothing cached and a connection
 * that hangs, that comes on top of the wait for the doc. [FirestoreProfileRepository.saveName] asks again.
 */
class FirestoreNameState internal constructor(
    private val session: FirestoreSession,
    private val auth: FirebaseAuth,
    private val reload: suspend (FirebaseUser) -> Unit,
) : NameState {
    constructor(session: FirestoreSession, auth: FirebaseAuth) : this(session, auth, { it.reload().await() })

    /** The app's name state: on the default Firebase app's Auth, the session's. */
    constructor(session: FirestoreSession) : this(session, FirebaseAuth.getInstance())

    override fun saved(): Flow<Boolean> =
        usersDoc(session, auth) { _, doc -> UsersDocName(doc.exists(), doc.stringOrNull(NAME) != null) }
            .nameSaved(ASK_AGAIN_MS) { auth.stillSignedInAfter(reload) }

    private companion object {
        /** Well over what a deletion needs from the users doc to the account. */
        const val ASK_AGAIN_MS = 5_000L
    }
}
