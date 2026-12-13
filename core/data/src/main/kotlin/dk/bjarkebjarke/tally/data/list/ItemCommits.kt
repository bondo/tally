package dk.bjarkebjarke.tally.data.list

import com.google.android.gms.tasks.Task
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code
import dk.bjarkebjarke.tally.data.household.started
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.list.AfterDenial
import dk.bjarkebjarke.tally.domain.list.ChangeRecord
import dk.bjarkebjarke.tally.domain.list.CountedWrites
import dk.bjarkebjarke.tally.domain.list.DeniedWrite
import dk.bjarkebjarke.tally.domain.list.ItemBatch
import dk.bjarkebjarke.tally.domain.list.ItemDenial
import dk.bjarkebjarke.tally.domain.list.ItemWrite
import dk.bjarkebjarke.tally.domain.list.ServerView
import dk.bjarkebjarke.tally.domain.list.UndoAdder
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * The item writes of [FirestoreItems] (M2.md L2) and what follows a denial of one (M2-20.2). Each change is noted in a
 * [ChangeRecord] when it is queued. A denied write is classified by M2-06's [CountedWrites.classify] on the list and
 * the item as the backend holds them, read in a transaction: its reads go to the backend, never to the phone's copy,
 * so they hold none of this client's pending writes (a `Source.SERVER` get merges them, [ServerView]). Then it is
 * dropped, told of ([denials]) or planned again on that state and resent ([CountedWrites.after]). Only while the
 * process lives: a write queued before a restart is sent again by Firestore, and its denial is not seen here.
 * [classified] is the tests' seam: each kind, once what follows it was done.
 */
internal class ItemCommits(
    private val session: FirestoreSession,
    private val auth: FirebaseAuth,
    private val classified: (DeniedWrite) -> Unit,
) {
    private val record = ChangeRecord()
    private val told = MutableSharedFlow<ItemDenial>(extraBufferCapacity = DENIALS)

    /** The denials the user is told of (ItemRemoved, ListFull, AccessLost); hot, so none is kept for later. */
    val denials: Flow<ItemDenial> = told.asSharedFlow()

    /**
     * The item write of [batch] on its item with [fields], stamped by [uid], and, when it counts something, the list's
     * counter update (M2.md L2): the add, a Save's edit and flip, a tick, a delete and an Undo. Queued, not awaited;
     * throws IllegalStateException on the instance a sign-out terminated.
     */
    fun commit(
        listId: String,
        batch: ItemBatch,
        fields: Map<String, Any?>,
        uid: String,
    ) = queue(Sent(listId, batch, fields, uid, record.note(listId, batch.change), 1))

    private fun queue(sent: Sent) {
        val batch = sent.batch
        val ref = session.items(sent.listId).document(batch.change.itemId)
        val stamped = sent.fields + stamp(sent.uid)
        val write = session.firestore().batch()
        when (batch.write) {
            ItemWrite.Create -> write.set(ref, stamped)
            ItemWrite.Update -> write.update(ref, stamped)
            ItemWrite.Delete -> write.delete(ref)
        }
        batch.countedItem?.let { counted ->
            val counts =
                listOf(ITEM_COUNT to batch.itemCountDelta, "haveCount" to batch.haveCountDelta)
                    .filter { it.second != 0 }
                    .associate { (key, delta) -> key to FieldValue.increment(delta.toLong()) }
            write.update(session.list(sent.listId), counts + mapOf("countedItem" to counted, UPDATED_AT to NOW))
        }
        // an update of an item deleted meanwhile can fail as not found rather than denied: the same "item removed"
        write.commit().addOnFailureListener { error ->
            if (error is FirebaseFirestoreException && error.code in DENIED) denied(sent)
        }
    }

    /**
     * [sent], denied: the server's state read and classified with this client's later change of its item, then what
     * [CountedWrites.after] says. A denied read is a list this client cannot read. Nothing when another user signed in
     * meanwhile, or when the read fails otherwise (no connection): there is nothing to classify on, and the listener
     * shows the server's state.
     */
    private fun denied(sent: Sent) {
        if (auth.currentUser?.uid != sent.uid) return
        val itemId = sent.batch.change.itemId
        started { serverView(sent.listId, itemId) }.addOnCompleteListener { read ->
            val error = (read.exception as? FirebaseFirestoreException)?.code
            val server =
                if (read.isSuccessful) {
                    read.result
                } else {
                    ServerView.Unreadable.takeIf {
                        error ==
                            Code.PERMISSION_DENIED
                    }
                }
            if (server != null) {
                val kind = CountedWrites.classify(sent.batch, server, record.later(sent.listId, itemId, sent.number))
                when (CountedWrites.after(kind, sent.sends)) {
                    AfterDenial.Drop -> Unit
                    AfterDenial.Show -> told.tryEmit(ItemDenial(sent.listId, itemId, kind))
                    AfterDenial.Resend -> (server as? ServerView.Readable)?.let { resend(sent, it.have) }
                }
                classified(kind)
            }
        }
    }

    /**
     * [sent] planned again on [have], the server's item (null: not there), and queued under its change's number; not
     * when the server holds it already. A create names no adder but the caller ([UndoAdder.resent]).
     */
    private fun resend(
        sent: Sent,
        have: Boolean?,
    ) {
        val again = CountedWrites.batch(sent.batch.change, have) ?: return
        val adder = UndoAdder.resent(sent.fields[CREATED_BY] as? String, sent.uid)
        val fields = if (again.write == ItemWrite.Create) sent.fields + (CREATED_BY to adder) else sent.fields
        try {
            queue(sent.copy(batch = again, fields = fields, sends = sent.sends + 1))
        } catch (expected: IllegalStateException) {
            // the instance a sign-out terminated: nothing to resend on
        }
    }

    /** The list's `itemCount` and the item's `have` in one transaction's reads; a list not there is unreadable. */
    private fun serverView(
        listId: String,
        itemId: String,
    ): Task<ServerView> {
        val list = session.list(listId)
        val item = session.items(listId).document(itemId)
        return session.firestore().runTransaction<ServerView> { tx ->
            val doc = tx.get(list)
            if (!doc.exists()) {
                ServerView.Unreadable
            } else {
                val have = tx.get(item).takeIf { it.exists() }?.let { it.getBoolean(HAVE) ?: false }
                ServerView.Readable((doc.getLong(ITEM_COUNT) ?: 0L).toInt(), have)
            }
        }
    }

    /** One batch as queued: its change's [number] in the [record] and how often it was sent, the first time 1. */
    private data class Sent(
        val listId: String,
        val batch: ItemBatch,
        val fields: Map<String, Any?>,
        val uid: String,
        val number: Long,
        val sends: Int,
    )

    private companion object {
        const val DENIALS = 16
        const val ITEM_COUNT = "itemCount"
        val DENIED = listOf(Code.PERMISSION_DENIED, Code.NOT_FOUND)
    }
}
