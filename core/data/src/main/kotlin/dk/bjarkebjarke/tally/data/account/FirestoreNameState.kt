package dk.bjarkebjarke.tally.data.account

import com.google.firebase.auth.FirebaseAuth
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.start.NameState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/** M1-39.1: whether the users doc holds a name (AUTH-12, P9). Not implemented yet. */
class FirestoreNameState(
    private val session: FirestoreSession,
    private val auth: FirebaseAuth,
) : NameState {
    constructor(session: FirestoreSession) : this(session, FirebaseAuth.getInstance())

    override fun saved(): Flow<Boolean> =
        flow {
            auth.currentUser?.let { session.firestore() } // reads nothing yet
            emit(false)
        }
}
