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
import dk.bjarkebjarke.tally.domain.list.HistoryBudget
import dk.bjarkebjarke.tally.domain.list.HistoryDelete
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.time.withTimeoutOrNull

/**
 * The history's part of a [ListDeletePass] (PLAN 3.1 History: delete the list; M3.md H11, H15; M3-12.1.3), on the
 * flagged [list] as the server answered it, by [uid]: every log, closed ones too, as far as it is in their
 * [HistoryDelete], a page of entries at a time, each log's document in the batch of its last entries. The first page of
 * a log is read again after each batch, so a run after one that ended anywhere goes on with what is left. Rules are not
 * filters, so each query starts where this caller may read: the logs at the list's `createdAt`, their entries there too
 * for the creator and at `historyFrom` for a member, who leaves what is older. My own log is no exception here: what a
 * start leaves out is not sent yet, and the server refuses it on a flagged list.
 * [commit] sends a batch in the pass's turn; the space on the phone is looked at before each read too (M2-372.4).
 * The entries are taken from the phone's [HistoryBudget], of [limit] a day (M3.md H16). A batch that is not answered in
 * time ends the day; it stays queued, so the pass's turn lasts till it is answered.
 */
internal class HistoryDeletePass(
    private val session: FirestoreSession,
    private val list: DocumentSnapshot,
    private val uid: String,
    private val limit: Int,
    private val after: suspend (PassStep) -> Unit,
    private val commit: suspend (WriteBatch.() -> Unit) -> Unit,
) {
    /** How it ended. */
    enum class End {
        /** The list may go now: it has no history, or it says that it is gone. */
        GONE,

        /** What is left is from before the share, which only the creator can delete. */
        THE_CREATORS,

        /** Today's budget is used up: a later day goes on. */
        WAITS,
    }

    private val budget = session.historyBudget

    /** Throws the first failure. */
    suspend fun run(): End {
        // null also while only this phone set it: the server refuses that on a flagged list
        val shared = list.getTimestamp(HISTORY_FROM)
        val created = list.getTimestamp("createdAt")
        if (shared == null || created == null) return End.GONE
        val logs = read(list.reference.collection("history").whereGreaterThanOrEqualTo(SINCE, created))
        val creator = list.getString("createdBy") == uid
        val part = HistoryDelete(creator, created, shared, private = list.getBoolean("historyPrivate") == true)
        val end =
            when {
                !logs.all { delete(it, part) } -> End.WAITS
                !part.whole -> End.THE_CREATORS
                !sent { update(list.reference, ListPayloads.historyCleared().toFirestore()) } -> End.WAITS
                else -> End.GONE
            }
        if (end == End.GONE) after(PassStep.CLEARED)
        return end
    }

    /** The entries of [log] that are in [part], then its document if that is too; false when the rest must wait. */
    private suspend fun delete(
        log: DocumentSnapshot,
        part: HistoryDelete<Timestamp>,
    ): Boolean {
        val changes = log.reference.collection("changes").whereGreaterThanOrEqualTo("at", part.from)
        val whole = part.takesLog(log.getTimestamp(SINCE))
        var last = false
        while (!last) {
            val entries = read(changes.limit(part.page.toLong()))
            val granted = budget.take(entries.size, limit)
            last = part.isLast(entries.size) && granted == entries.size
            val gone =
                entries.take(granted ?: 0).map { it.reference } + listOfNotNull(log.reference.takeIf { last && whole })
            if (granted == null || (gone.isNotEmpty() && !sent { gone.forEach(::delete) })) return false
            if (gone.isNotEmpty()) after(PassStep.LOG)
        }
        return true
    }

    /**
     * [commit]; false when it was not answered in time, which ends the day, but not after a sign-out: a call on the
     * instance that it terminated may never answer, whatever the limits, and the day is also of who signs in next.
     */
    private suspend fun sent(batch: WriteBatch.() -> Unit): Boolean {
        val answered = withTimeoutOrNull(budget.answerIn) { commit(batch) } != null
        if (!answered && session.holds(list.reference.firestore)) budget.end()
        return answered
    }

    private suspend fun read(query: Query): List<DocumentSnapshot> =
        session.startedWithRoom { query.get(Source.SERVER) }.await().documents

    private companion object {
        /** The list's key that says it has a history, from when on the others read it (M3.md H13). */
        const val HISTORY_FROM = "historyFrom"
        const val SINCE = "since"
    }
}
