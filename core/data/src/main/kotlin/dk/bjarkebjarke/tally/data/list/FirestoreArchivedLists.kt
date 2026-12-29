package dk.bjarkebjarke.tally.data.list

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentReference
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.data.shape.UserPayloads
import dk.bjarkebjarke.tally.domain.list.ArchivedLists
import dk.bjarkebjarke.tally.domain.list.Archiving
import dk.bjarkebjarke.tally.domain.list.archivedIds
import dk.bjarkebjarke.tally.domain.list.canArchive
import kotlinx.coroutines.flow.Flow

/**
 * [ArchivedLists] over Firestore (M2-199.1, M2.md 8.2): `users/{uid}.archived`, read and written as
 * [FirestorePinnedLists] does `pinned`: no read at app start, one `update()` by array union or remove, queued and
 * never waited for (N2). An archive takes the pin off in that same write (N13).
 */
class FirestoreArchivedLists(
    session: FirestoreSession,
    auth: FirebaseAuth,
) : ArchivedLists {
    constructor(session: FirestoreSession) : this(session, FirebaseAuth.getInstance())

    private val marks = MyListMarks(session, auth, "archived", ::archivedIds)

    override fun archived(): Flow<Set<String>> = marks.ids()

    override suspend fun archive(listId: String): Archiving {
        val doc = marks.doc()
        return when {
            doc == null -> Archiving.Failed

            // The rules refuse a list past the limit (N1), so nothing is queued and the pin stays (N9).
            !canArchive(marks.cached(doc), listId) -> Archiving.Full

            else -> queue(doc, listId, UserPayloads.archive(listId))
        }
    }

    override suspend fun unarchive(listId: String): Archiving {
        val doc = marks.doc() ?: return Archiving.Failed
        return queue(doc, listId, UserPayloads.unarchive(listId))
    }

    private fun queue(
        doc: DocumentReference,
        listId: String,
        fields: Map<String, Any?>,
    ): Archiving = if (marks.queue(doc, listId, fields)) Archiving.Sent else Archiving.Failed
}
