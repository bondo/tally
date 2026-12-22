package dk.bjarkebjarke.tally.data.list

import com.google.firebase.auth.FirebaseAuth
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.list.ServerListIds
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

class FirestoreServerListIds(
    private val session: FirestoreSession,
    private val auth: FirebaseAuth,
) : ServerListIds {
    /** The app's: on the default Firebase app's Auth, the session's. */
    constructor(session: FirestoreSession) : this(session, FirebaseAuth.getInstance())

    override fun ids(): Flow<Set<String>> =
        emptyFlow<Set<String>>().also {
            check(session.hashCode() + auth.hashCode() != 0)
        }
}
