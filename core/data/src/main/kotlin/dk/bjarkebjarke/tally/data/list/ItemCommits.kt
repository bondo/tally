package dk.bjarkebjarke.tally.data.list

import com.google.android.gms.tasks.Task
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code
import dk.bjarkebjarke.tally.data.household.started
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.data.shape.ItemPayloads
import dk.bjarkebjarke.tally.data.shape.key
import dk.bjarkebjarke.tally.data.shape.toFirestore
import dk.bjarkebjarke.tally.domain.list.AfterDenial
import dk.bjarkebjarke.tally.domain.list.ChangeRecord
import dk.bjarkebjarke.tally.domain.list.CountedWrites
import dk.bjarkebjarke.tally.domain.list.DeniedCreates
import dk.bjarkebjarke.tally.domain.list.DeniedWrite
import dk.bjarkebjarke.tally.domain.list.GivenBack
import dk.bjarkebjarke.tally.domain.list.ItemBatch
import dk.bjarkebjarke.tally.domain.list.ItemChange
import dk.bjarkebjarke.tally.domain.list.ItemDenial
import dk.bjarkebjarke.tally.domain.list.ItemWrite
import dk.bjarkebjarke.tally.domain.list.LaterChanges
import dk.bjarkebjarke.tally.domain.list.ListSchema
import dk.bjarkebjarke.tally.domain.list.ServerView
import dk.bjarkebjarke.tally.domain.list.UndoAdder
import dk.bjarkebjarke.tally.domain.list.UpdateDenial

/** The read of the list and the item after a denial of a write on them: its Firestore instance, list id, item id. */
internal typealias ReadBack = (FirebaseFirestore, String, String) -> Task<ServerView>

/** The tests' seam: a task the answer of a queued batch's commit waits for, or null: the batch. */
internal typealias CommitGate = (ItemBatch) -> Task<Unit>?

/** [ItemCommits]' test seams: the server's state after a denial ([readBack]), a commit's answer held ([gate]). */
internal class CommitSeams(
    val readBack: ReadBack? = null,
    val gate: CommitGate? = null,
)

/**
 * The item writes of [FirestoreItems] (M2.md L2), each noted in a [ChangeRecord], and what follows a denial (M2-20.2):
 * M2-06's [CountedWrites.classify] on the list and item read in a transaction, whose reads skip the phone's copy and
 * so this client's pending writes ([ServerView]), then a drop, a resend or an [ItemDenial] on the session
 * ([CountedWrites.after]). M2-20.4.1: a tick or edit denied while this client's own create of its item is denied is
 * held ([DeniedCreates]), not read back nor classified, and planned again on the item once it exists
 * ([CountedWrites.replay]), or dropped with the create, whose item then shows no "removed". M2-20.4.2: every tick or
 * edit's answer is noted ([DeniedCreates.answered]), so a create found on the server by its read-back gives back once
 * the ticks and edits queued before are answered. #1137: a denied write whose read-back finds the list read-only for
 * this app (LIST-01.8) is not resent and gives nothing back; what is dropped so is told of. A give-back whose create
 * was read back before a newer app's write is still sent, as any write queued before it. Only while the process lives:
 * a write queued before a restart is resent by Firestore, unseen here. [classified], [seams]: the tests' seams.
 */
internal class ItemCommits(
    private val session: FirestoreSession,
    private val auth: FirebaseAuth,
    private val classified: (DeniedWrite) -> Unit,
    private val seams: CommitSeams = CommitSeams(),
) {
    private val record = ChangeRecord()
    private val creates = DeniedCreates<Sent>()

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
    ) {
        val number = record.note(listId, batch.change)
        when (batch.write) {
            ItemWrite.Create -> creates.sent(listId, batch.change.itemId, number)
            ItemWrite.Update -> creates.updateSent(listId, number, batch.change)
            ItemWrite.Delete -> Unit
        }
        queue(Sent(listId, batch, fields, uid, number, 1))
    }

    /**
     * [sent] queued; once answered: a create gives back what it held ([back]), a denial is [denied], else [lost]; a
     * tick or edit's answer is then noted ([DeniedCreates.answered]).
     */
    private fun queue(sent: Sent) {
        val batch = sent.batch
        val ref = session.items(sent.listId).document(batch.change.itemId)
        val stamped = sent.fields + ItemPayloads.stamp(sent.uid)
        val db = session.firestore()
        val write = db.batch()
        when (batch.write) {
            ItemWrite.Create -> write.set(ref, stamped.toFirestore())
            ItemWrite.Update -> write.update(ref, stamped.toFirestore())
            ItemWrite.Delete -> write.delete(ref)
        }
        batch.countedItem?.let { counted ->
            write.update(session.list(sent.listId), ItemPayloads.counts(batch, counted).toFirestore())
        }
        val commit = write.commit()
        val gate = seams.gate?.invoke(batch)
        (gate?.continueWithTask { commit } ?: commit).addOnCompleteListener { done ->
            when {
                done.isSuccessful -> (batch.change as? ItemChange.Create)?.let { back(sent, db, it.have) }
                done.exception.isDenial() -> denied(sent)
                else -> lost(sent)
            }
            if (batch.write == ItemWrite.Update) { // M2-20.4.2: it may end found creates' wait, guarded as a give-back
                giveBack(sent.uid, db, creates.answered(sent.listId, batch.change.itemId, sent.number))
            }
        }
    }

    /**
     * [sent], denied: the server's state read and classified with this client's later change of its item, then what
     * [CountedWrites.after] says: a Show is told of ([FirestoreSession.told]) before it is [classified]. A denied read
     * is a list this client cannot read. Nothing unless [follows] says so. M2-20.4.1: a create's denial is noted first;
     * a held tick or edit is not read back ([DeniedCreates.updateDenied]).
     */
    private fun denied(sent: Sent) {
        val itemId = sent.batch.change.itemId
        val quiet =
            when (sent.batch.write) {
                ItemWrite.Create -> {
                    creates.denied(sent.listId, itemId, sent.number)
                    false
                }

                ItemWrite.Update -> {
                    when (creates.updateDenied(sent.listId, sent.number, sent.batch.change, sent)) {
                        UpdateDenial.Held -> return
                        UpdateDenial.Quiet -> true
                        UpdateDenial.Classify -> false
                    }
                }

                ItemWrite.Delete -> {
                    false
                }
            }
        val db = session.firestore()
        val readBack = seams.readBack ?: session::serverView
        started { readBack(db, sent.listId, itemId) }.addOnCompleteListener { read ->
            if (session.follows(read, auth, sent.uid, db)) {
                val server = if (read.isSuccessful) read.result else ServerView.Unreadable
                classified(answer(sent, server, db, quiet))
            } else {
                lost(sent)
            }
        }
    }

    /**
     * [sent], denied, classified on [server] and followed as [CountedWrites.after] says; an ItemRemoved is not told of
     * when [quiet]. A denied create whose item is there (Benign) is found ([DeniedCreates.found]): it gives back what
     * it held at once, or once the ticks and edits it waits for are answered, or, on a list read-only for this app,
     * drops it ([dropHeld]); one not resent is [lost].
     */
    private fun answer(
        sent: Sent,
        server: ServerView,
        db: FirebaseFirestore,
        quiet: Boolean,
    ): DeniedWrite {
        val itemId = sent.batch.change.itemId
        val later = record.after(sent.listId, itemId, sent.number)
        val kind = CountedWrites.classify(sent.batch, server, later)
        val readable = server as? ServerView.Readable
        val resent =
            when (CountedWrites.after(kind, sent.sends, readable?.editable == true)) {
                AfterDenial.Drop -> {
                    false
                }

                AfterDenial.Show -> {
                    if (!quiet ||
                        kind != DeniedWrite.ItemRemoved
                    ) {
                        session.told.tryEmit(ItemDenial(sent.listId, itemId, kind))
                    }
                    false
                }

                AfterDenial.Resend -> {
                    readable?.let { resend(sent, it.have, later) } ?: false
                }
            }
        when {
            sent.batch.write != ItemWrite.Create || resent -> Unit
            kind != DeniedWrite.Benign || readable == null -> lost(sent)
            readable.editable -> back(sent, db, readable.have, found = true)
            else -> dropHeld(sent, readable.have)
        }
        return kind
    }

    /**
     * [sent] planned again on [have], the server's item (null: not there), and queued under its change's number; not
     * when the server holds it already. A create names no adder but the caller ([UndoAdder.resent]); an edit only the
     * fields this client did not edit again since ([later], [CountedWrites.unrestated]; M2-79.1). Whether it was
     * queued.
     */
    private fun resend(
        sent: Sent,
        have: Boolean?,
        later: LaterChanges,
    ): Boolean {
        val again = CountedWrites.batch(CountedWrites.unrestated(sent.batch.change, later), have) ?: return false
        val adder = UndoAdder.resent(sent.fields[CREATED_BY] as? String, sent.uid)
        val keys = (again.change as? ItemChange.Edit)?.fields?.map { it.key }
        val fields =
            when {
                again.write == ItemWrite.Create -> sent.fields + (CREATED_BY to adder)
                keys != null -> sent.fields.filterKeys { it in keys }
                else -> sent.fields
            }
        return queued { queue(sent.copy(batch = again, fields = fields, sends = sent.sends + 1)) }
    }

    /**
     * [create], this client's create, is on the server with [have]: committed (M2-20.4.1), or [found] by its read-back
     * (M2-20.4.2, [DeniedCreates.found]): what it held, given back now if due.
     */
    private fun back(
        create: Sent,
        db: FirebaseFirestore,
        have: Boolean?,
        found: Boolean = false,
    ) {
        val (listId, itemId) = create.listId to create.batch.change.itemId
        val held =
            if (found) {
                creates.found(
                    listId,
                    itemId,
                    create.number,
                    have,
                )
            } else {
                creates.back(listId, itemId, create.number)
            }
        giveBack(create.uid, db, listOf(GivenBack(have, held)))
    }

    /**
     * M2-20.4.1: [backs], the ticks and edits of an item held while this client's creates of it were denied, less what
     * a later one changes again ([DeniedCreates.back]), once the item is on the server: each create's planned again on
     * its have in the order they were made, the oldest create first ([CountedWrites.replayed]), and queued, each under
     * its own number as a resend, an edit with only the fields it still sets; only for [uid], who made them, on [db],
     * the instance they were queued on.
     */
    private fun giveBack(
        uid: String,
        db: FirebaseFirestore,
        backs: List<GivenBack<Sent>>,
    ) {
        val planned = CountedWrites.replayed(backs)
        if (planned.isEmpty() || auth.currentUser?.uid != uid || !session.holds(db)) return
        planned.forEach { (sent, batch) ->
            val edit = batch.change as? ItemChange.Edit
            val fields =
                edit?.fields?.map { it.key }?.let { keys -> sent.fields.filterKeys { it in keys } } ?: sent.fields
            if (!queued { queue(sent.copy(batch = batch, fields = fields, sends = sent.sends + 1)) }) return
        }
    }

    /**
     * #1137: [create]'s item is on the server with [have], on a list read-only for this app: what it held is not given
     * back; each change that would have been sent is told of as dropped. One not answered yet is no longer held, so
     * its own denial is read back.
     */
    private fun dropHeld(
        create: Sent,
        have: Boolean?,
    ) {
        val (listId, itemId) = create.listId to create.batch.change.itemId
        val held = creates.back(listId, itemId, create.number)
        repeat(CountedWrites.replayed(listOf(GivenBack(have, held))).size) {
            session.told.tryEmit(ItemDenial(listId, itemId, DeniedWrite.Rejected))
        }
    }

    /** [sent], when a create: it will not be sent again and its item is not there by it, so what it held is dropped. */
    private fun lost(sent: Sent) {
        if (sent.batch.write == ItemWrite.Create) creates.gone(sent.listId, sent.batch.change.itemId, sent.number)
    }

    /** Whether [write] queued; false on the instance a sign-out terminated (nothing in it suspends). */
    private inline fun queued(write: () -> Unit): Boolean =
        try {
            write()
            true
        } catch (expected: IllegalStateException) {
            false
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
}

/**
 * Whether [ItemCommits] and [ListCommits] follow the denial of a write [uid] made on [db], once [read], the read-back
 * after it, is answered. Not when another user signed in or a sign-out came between (the instance of the read is no
 * longer the session's), nor when the read failed otherwise than denied (no connection): there is nothing to classify
 * on, and the listener shows the server's state.
 */
internal fun FirestoreSession.follows(
    read: Task<*>,
    auth: FirebaseAuth,
    uid: String,
    db: FirebaseFirestore,
): Boolean = (read.isSuccessful || read.exception.isDenial()) && auth.currentUser?.uid == uid && holds(db)

internal fun Exception?.isDenial() = this is FirebaseFirestoreException && code == Code.PERMISSION_DENIED

private const val ITEM_COUNT = "itemCount"

/**
 * The list's `itemCount`, whether this app may write it (its `schemaVersion`, #1137) and the item's `have` in one
 * transaction's reads; a list not there or being deleted (M2.md L4), which the open list leaves too, is unreadable.
 * [ItemCommits]' read-back after a denial, which the emulator tests' held read-backs call too.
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
            val editable = ListSchema.editable(ListDocs.schemaVersion(doc))
            ServerView.Readable((doc.getLong(ITEM_COUNT) ?: 0L).toInt(), have, editable)
        }
    }
}
