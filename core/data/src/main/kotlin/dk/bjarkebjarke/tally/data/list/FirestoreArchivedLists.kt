package dk.bjarkebjarke.tally.data.list

import com.google.firebase.auth.FirebaseAuth
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.list.ArchivedLists
import dk.bjarkebjarke.tally.domain.list.Archiving
import kotlinx.coroutines.flow.Flow

/** [ArchivedLists] over Firestore; not built yet. */
class FirestoreArchivedLists(
    session: FirestoreSession,
    auth: FirebaseAuth,
) : ArchivedLists {
    constructor(session: FirestoreSession) : this(session, FirebaseAuth.getInstance())

    private val pins = FirestorePinnedLists(session, auth)

    override fun archived(): Flow<Set<String>> = pins.pinned()

    override suspend fun archive(listId: String): Archiving = pins.unpin(listId).let { Archiving.Failed }

    override suspend fun unarchive(listId: String): Archiving = pins.pin(listId).let { Archiving.Failed }
}
