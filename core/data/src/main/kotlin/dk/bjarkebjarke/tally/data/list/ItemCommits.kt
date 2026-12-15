package dk.bjarkebjarke.tally.data.list

import com.google.android.gms.tasks.Task
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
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
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/** The read of the list and the item after a denial of a write on them: its Firestore instance, list id, item id. */
internal typealias ReadBack = (FirebaseFirestore, String, String) -> Task<ServerView>

/**
 * The item writes of [FirestoreItems] (M2.md L2), each noted in a [ChangeRecord], and what follows a denial (M2-20.2):
 * M2-06's [CountedWrites.classify] on the list and item read in a transaction, whose reads skip the phone's copy and
 * so this client's pending writes ([ServerView]), then a drop, a resend or an [ItemDenial] on [denials]
 * ([CountedWrites.after]). Only while the process lives: a write queued before a restart is resent by Firestore, unseen
 * here. [classified], [readBack]: seams.
 */
internal class ItemCommits(
    private val session: FirestoreSession,
    private val auth: FirebaseAuth,
    private val classified: (DeniedWrite) -> Unit,
    private val readBack: ReadBack? = null, // the tests' seam: the server's state after a denial
) {
    private val record = ChangeRecord()

    /** Never suspends nor fails an emit: past [DENIALS] not yet collected, the oldest is dropped. */
    private val told = MutableSharedFlow<ItemDenial>(0, DENIALS, BufferOverflow.DROP_OLDEST)

    /** The denials the user is told of (ItemRemoved, ListFull, AccessLost), each once; hot: none is kept for later. */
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
        write.commit().addOnFailureListener { error ->
            if (error is FirebaseFirestoreException && error.code == Code.PERMISSION_DENIED) denied(sent)
        }
    }

    /**
     * [sent], denied: the server's state read and classified with this client's later change of its item, then what
     * [CountedWrites.after] says: a Show is told of ([denials]) before it is [classified]. A denied read is a list this
     * client cannot read. Nothing when another user signed in or a sign-out came between (the instance of the read is
     * no longer the session's), or when the read fails otherwise (no connection): there is nothing to classify on, and
     * the listener shows the server's state.
     */
    private fun denied(sent: Sent) {
        val db = session.firestore()
        val itemId = sent.batch.change.itemId
        val readBack = readBack ?: session::serverView
        started { readBack(db, sent.listId, itemId) }.addOnCompleteListener { read ->
            val denied = (read.exception as? FirebaseFirestoreException)?.code == Code.PERMISSION_DENIED
            val server = if (read.isSuccessful) read.result else ServerView.Unreadable.takeIf { denied }
            if (server != null && auth.currentUser?.uid == sent.uid && session.holds(db)) {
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
    }
}

private const val ITEM_COUNT = "itemCount"

/**
 * The list's `itemCount` and the item's `have` in one transaction's reads; a list not there or being deleted
 * (M2.md L4), which the open list leaves too, is unreadable. [ItemCommits]' read-back after a denial, which the
 * emulator tests' held read-backs call too.
 */
internal fun FirestoreSession.serverView(
    db: FirebaseFirestore,
    listId: String,
    itemId: String,
): Task<ServerView> {
    val list = list(listId)
    val item = items(listId).document(itemId)
    return db.runTransaction<ServerView> { tx ->
        val doc = tx.get(list)
        if (!doc.exists() || doc.getBoolean("deleting") == true) {
            ServerView.Unreadable
        } else {
            val have = tx.get(item).takeIf { it.exists() }?.let { it.getBoolean(HAVE) ?: false }
            ServerView.Readable((doc.getLong(ITEM_COUNT) ?: 0L).toInt(), have)
        }
    }
}
