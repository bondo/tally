package dk.bjarkebjarke.tally.data.account

import com.google.firebase.auth.FirebaseAuth
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.account.ProfileRepository

/** M1-39.1: the users doc's name (P9). Not implemented yet. */
class FirestoreProfileRepository(
    private val session: FirestoreSession,
    private val auth: FirebaseAuth,
) : ProfileRepository {
    constructor(session: FirestoreSession) : this(session, FirebaseAuth.getInstance())

    override suspend fun saveName(name: String) {
        auth.currentUser?.let { session.firestore() } // writes nothing yet
    }
}
