package dk.bjarkebjarke.tally.data.list

import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.Source
import com.google.firebase.firestore.WriteBatch
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.data.session.startedWithRoom
import dk.bjarkebjarke.tally.data.shape.ListPayloads
import dk.bjarkebjarke.tally.data.shape.toFirestore
import dk.bjarkebjarke.tally.domain.list.HistoryDelete
import kotlinx.coroutines.tasks.await

/**
 * The history's part of a [ListDeletePass] (PLAN 3.1 History: delete the list; M3.md H11, H15; M3-12.1.3), on the
 * flagged [list] as the server answered it, by [uid]: every log, closed ones too, as far as it is in their
 * [HistoryDelete], a page of entries at a time, each log's document in the batch of its last entries. The first page of
 * a log is read again after each batch, so a run after one that ended anywhere goes on with what is left. Rules are not
 * filters, so each query starts where this caller may read: the logs at the list's `createdAt`, their entries there too
 * for the creator and at `historyFrom` for a member, who leaves what is older. My own log is no exception here: what a
 * start leaves out is not sent yet, and the server refuses it on a flagged list.
 * [commit] sends a batch in the pass's turn; the space on the phone is looked at before each read too (M2-372.4).
 */
internal class HistoryDeletePass(
    private val session: FirestoreSession,
    private val list: DocumentSnapshot,
    private val uid: String,
    private val after: suspend (PassStep) -> Unit,
    private val commit: suspend (WriteBatch.() -> Unit) -> Unit,
) {
    /**
     * Whether the list may go now: at once without a history, else once the list says that it is gone; false when a
     * share hid a part of it, which only the creator can delete. Throws the first failure.
     */
    suspend fun run(): Boolean {
        // null also while only this phone set it: the server refuses that on a flagged list
        val shared = list.getTimestamp(HISTORY_FROM)
        val created = list.getTimestamp("createdAt")
        if (shared == null || created == null) return true
        val logs = read(list.reference.collection("history").whereGreaterThanOrEqualTo(SINCE, created))
        val creator = list.getString("createdBy") == uid
        val part = HistoryDelete(creator, created, shared, private = list.getBoolean("historyPrivate") == true)
        logs.forEach { delete(it, part) }
        if (part.whole) {
            commit { update(list.reference, ListPayloads.historyCleared().toFirestore()) }
            after(PassStep.CLEARED)
        }
        return part.whole
    }

    /** The entries of [log] that are in [part], then its document if that is too. */
    private suspend fun delete(
        log: DocumentSnapshot,
        part: HistoryDelete<Timestamp>,
    ) {
        val changes = log.reference.collection("changes").whereGreaterThanOrEqualTo("at", part.from)
        val whole = part.takesLog(log.getTimestamp(SINCE))
        do {
            val entries = read(changes.limit(part.page.toLong()))
            val last = part.isLast(entries.size)
            val gone = entries.map { it.reference } + listOfNotNull(log.reference.takeIf { last && whole })
            if (gone.isNotEmpty()) {
                commit { gone.forEach(::delete) }
                after(PassStep.LOG)
            }
        } while (!last)
    }

    private suspend fun read(query: Query): List<DocumentSnapshot> =
        session.startedWithRoom { query.get(Source.SERVER) }.await().documents

    private companion object {
        /** The list's key that says it has a history, from when on the others read it (M3.md H13). */
        const val HISTORY_FROM = "historyFrom"
        const val SINCE = "since"
    }
}
