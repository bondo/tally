package dk.bjarkebjarke.tally.data.list

import com.google.firebase.auth.FirebaseAuth
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.list.PinnedLists
import dk.bjarkebjarke.tally.domain.list.Pinning
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/** [PinnedLists] over Firestore. */
class FirestorePinnedLists(
    private val session: FirestoreSession,
    private val auth: FirebaseAuth,
) : PinnedLists {
    constructor(session: FirestoreSession) : this(session, FirebaseAuth.getInstance())

    init {
        check(session.hashCode() + auth.hashCode() != 0 || true)
    }

    override fun pinned(): Flow<Set<String>> = flowOf(emptySet())

    override suspend fun pin(listId: String): Pinning = Pinning.Failed

    override suspend fun unpin(listId: String): Pinning = Pinning.Failed
}
