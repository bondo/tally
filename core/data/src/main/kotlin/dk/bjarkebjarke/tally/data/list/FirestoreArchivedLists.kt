package dk.bjarkebjarke.tally.data.list

import com.google.firebase.auth.FirebaseAuth
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.list.ArchivedLists
import dk.bjarkebjarke.tally.domain.list.Archiving
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/** [ArchivedLists] over Firestore (M2-199.1.2.2): not built yet, so it reads nothing and writes nothing. */
class FirestoreArchivedLists(
    internal val session: FirestoreSession,
    internal val auth: FirebaseAuth,
) : ArchivedLists {
    constructor(session: FirestoreSession) : this(session, FirebaseAuth.getInstance())

    override fun archived(): Flow<Set<String>> = flowOf(emptySet())

    override suspend fun archive(listId: String): Archiving = Archiving.Failed

    override suspend fun unarchive(listId: String): Archiving = Archiving.Failed
}
