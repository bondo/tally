package dk.bjarkebjarke.tally.data.list

import com.google.android.gms.tasks.Task
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code
import com.google.firebase.firestore.Source
import com.google.firebase.firestore.WriteBatch
import dk.bjarkebjarke.tally.data.household.started
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.data.session.startedWithRoom
import dk.bjarkebjarke.tally.domain.list.DeleteAnswer
import dk.bjarkebjarke.tally.domain.list.FreeSpace
import dk.bjarkebjarke.tally.domain.list.HistoryBudget
import dk.bjarkebjarke.tally.domain.list.ListDeletion
import kotlinx.coroutines.tasks.asDeferred
import kotlinx.coroutines.tasks.await

/**
 * The pass of PLAN 3.1 Delete list (M2.md L4, #208) on [list], whose `deleting` flag was queued: once [run]'s
 * `acknowledged` says the server holds it, the list and its items are read from the server once and the items deleted
 * in pages of [PAGE] (L10), then the list, in one batch with its order document when it ever had one (M2.md K19; none
 * can start once the list is flagged), all on [list]'s instance. Between them goes its history ([HistoryDeletePass],
 * M3.md H11): when some of it is only its creator's to delete, a member's pass ends there, as [ListDeletion.Deleted],
 * and the creator's next start does the rest; when the day's [HistoryBudget] is used up, it ends as
 * [ListDeletion.Left] and [waits] (M3-12.1.2). A step denied, or that found no list, reads the list again from the
 * server ([DeleteAnswer]): denied (gone or no longer readable, which a client cannot tell apart) or answered with no
 * list is [ListDeletion.Deleted], with no SYNC-02 message; still flagged reads the list and its items again and
 * retries, at most [PASSES] passes in all; readable and not flagged (the flag itself was denied; it never goes back) is
 * [ListDeletion.Failed], or [ListDeletion.ReadOnly] when a newer app wrote the list. Any other failure (offline server
 * read, an instance a sign-out terminated, too little free space on the phone) is [ListDeletion.Left]; a call in flight
 * on an instance being terminated may never answer, which only holds the caller's coroutine. The space ([FreeSpace],
 * M2-372.4) is looked at before the list and its items are read, as Firestore stores what it reads, and before each
 * batch. All of it is one turn on [passes], which a cancelled pass keeps till the batch it sent is answered
 * (M3-12.1.1). [uid] is the signed-in user's; [after] runs after each [PassStep] (tests).
 */
internal class ListDeletePass(
    private val session: FirestoreSession,
    private val list: DocumentReference,
    private val uid: String,
    private val passes: DeletePasses,
    private val after: suspend (PassStep) -> Unit,
    private val read: () -> Task<DocumentSnapshot> = { list.get(Source.SERVER) },
) {
    /** Whether it stopped only for the day's [HistoryBudget], so that a later day goes on; not after a sign-out. */
    var waits = false
        private set

    /** Whether the server answered that the list has no item any more: a flagged one gets none, however this ends. */
    var emptied = false
        private set

    /** [run] in a run over several lists: nothing is sent, and it [waits], once an unanswered page ended the day. */
    suspend fun runInDay(acknowledged: suspend () -> Unit): ListDeletion {
        waits = session.historyBudget.over()
        return if (waits) ListDeletion.Left else run(acknowledged = acknowledged)
    }

    /** [limit]: the entries of the history that may go today. */
    suspend fun run(
        limit: Int = HistoryBudget.A_DAY,
        acknowledged: suspend () -> Unit,
    ): ListDeletion = passes.alone(list.id) { inTurn(it, limit, acknowledged) }

    private suspend fun inTurn(
        turn: DeletePasses.Turn,
        limit: Int,
        acknowledged: suspend () -> Unit,
    ): ListDeletion {
        repeat(PASSES) { pass ->
            val ended =
                try {
                    if (pass == 0) acknowledged()
                    deleteAll(turn, limit)
                } catch (e: FirebaseFirestoreException) {
                    if (e.asAnswer().readsAgain()) ended(session.startedWithRoom(read).ended()) else ListDeletion.Left
                }
            if (ended != null) return ended
        }
        return ListDeletion.Left
    }

    private suspend fun deleteAll(
        turn: DeletePasses.Turn,
        limit: Int,
    ): ListDeletion {
        if (!FreeSpace.enough(session.freeSpace())) return ListDeletion.Left
        val answer = started { list.get(Source.SERVER) } // the phone's copy may not know of another phone's order
        val items = started { list.collection("items").get(Source.SERVER) }.await().documents.map { it.reference }
        val stored = answer.await()
        after(PassStep.READ)
        items.chunked(PAGE).forEach { page ->
            commit(turn) { page.forEach(::delete) }
            after(PassStep.PAGE)
        }
        emptied = true
        val history = HistoryDeletePass(session, stored, uid, limit, after) { deletes -> commit(turn, deletes) }.run()
        if (history == HistoryDeletePass.End.GONE) {
            commit(turn) {
                if (hasHandOrder(stored)) delete(handOrderDoc(list))
                delete(list)
            }
        }
        val stopped = history == HistoryDeletePass.End.WAITS
        waits = stopped && session.holds(list.firestore)
        return if (stopped) ListDeletion.Left else ListDeletion.Deleted
    }

    private suspend fun commit(
        turn: DeletePasses.Turn,
        deletes: WriteBatch.() -> Unit,
    ) {
        val db = list.firestore
        val sent = session.startedWithRoom { db.batch().apply(deletes).commit() }
        turn.sent = sent.asDeferred()
        sent.await()
    }

    /** How the delete ended, by the [check] of the list after a step that failed: null (retry) while still flagged. */
    fun ended(check: Task<DocumentSnapshot>): ListDeletion? =
        (if (check.isSuccessful) check.result.asAnswer() else check.exception.asAnswer()).ended()

    private fun DocumentSnapshot.asAnswer(): DeleteAnswer =
        if (exists()) {
            DeleteAnswer.Found(deleting = getBoolean(DELETING) == true, ListDocs.schemaVersion(this))
        } else {
            DeleteAnswer.NoList
        }

    private fun Exception?.asAnswer(): DeleteAnswer =
        when ((this as? FirebaseFirestoreException)?.code) {
            Code.PERMISSION_DENIED -> DeleteAnswer.Denied
            Code.NOT_FOUND -> DeleteAnswer.NoList
            else -> DeleteAnswer.None
        }

    companion object {
        const val PAGE = 5
        const val PASSES = 3
        const val DELETING = "deleting"
    }
}
