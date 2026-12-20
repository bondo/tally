package dk.bjarkebjarke.tally.data.account

import com.google.firebase.auth.FirebaseAuth
import dk.bjarkebjarke.tally.data.household.stringOrNull
import dk.bjarkebjarke.tally.data.household.usersDoc
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.start.NameState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * The name gate's source (AUTH-12, P9) over Firestore (M1-39.1): whether `users/{uid}` of the user Firebase Auth has
 * signed in holds a name, on [session]'s instance, followed live, so a name saveName queued counts at once, offline
 * too. No doc, signed out or a failed listener: no name (the gate's safe side, StartViewModel). With nothing cached
 * for the doc it waits briefly for the server, then goes on with no name (M1-39.5).
 */
class FirestoreNameState(
    private val session: FirestoreSession,
    private val auth: FirebaseAuth,
) : NameState {
    /** The app's name state: on the default Firebase app's Auth, the session's. */
    constructor(session: FirestoreSession) : this(session, FirebaseAuth.getInstance())

    override fun saved(): Flow<Boolean> =
        usersDoc(session, auth) { _, doc -> doc.stringOrNull(NAME) != null }
            .map { it == true }
            .distinctUntilChanged()
}
