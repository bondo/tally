package dk.bjarkebjarke.tally.data.list

import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code
import com.google.firebase.firestore.Source
import com.google.firebase.firestore.WriteBatch
import dk.bjarkebjarke.tally.data.household.started
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.data.session.hasRoom
import dk.bjarkebjarke.tally.data.session.transaction
import dk.bjarkebjarke.tally.data.shape.ItemPayloads
import dk.bjarkebjarke.tally.data.shape.key
import dk.bjarkebjarke.tally.data.shape.toFirestore
import dk.bjarkebjarke.tally.domain.list.AfterDenial
import dk.bjarkebjarke.tally.domain.list.ChangeRecord
import dk.bjarkebjarke.tally.domain.list.CountedWrites
import dk.bjarkebjarke.tally.domain.list.DeniedCreates
import dk.bjarkebjarke.tally.domain.list.DeniedLists
import dk.bjarkebjarke.tally.domain.list.DeniedWrite
import dk.bjarkebjarke.tally.domain.list.GivenBack
import dk.bjarkebjarke.tally.domain.list.ItemBatch
import dk.bjarkebjarke.tally.domain.list.ItemChange
import dk.bjarkebjarke.tally.domain.list.ItemDenial
import dk.bjarkebjarke.tally.domain.list.ItemField
import dk.bjarkebjarke.tally.domain.list.ItemWrite
import dk.bjarkebjarke.tally.domain.list.KeptLists
import dk.bjarkebjarke.tally.domain.list.LaterChanges
import dk.bjarkebjarke.tally.domain.list.ListDenial
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListSchema
import dk.bjarkebjarke.tally.domain.list.OpenHistory
import dk.bjarkebjarke.tally.domain.list.RefusedStep
import dk.bjarkebjarke.tally.domain.list.ServerView
import dk.bjarkebjarke.tally.domain.list.UndoAdder
import dk.bjarkebjarke.tally.domain.list.UpdateDenial
import dk.bjarkebjarke.tally.domain.list.Wanted
import dk.bjarkebjarke.tally.domain.list.fields
import dk.bjarkebjarke.tally.domain.list.haveApart
import dk.bjarkebjarke.tally.domain.list.unsent
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** The read of the list and the item after a denial of a write on them: its Firestore instance, list id, item id. */
internal typealias ReadBack = (FirebaseFirestore, String, String) -> Task<ServerView>

/** The tests' seam: a task the answer of a queued batch's commit waits for, or null: the batch. */
internal typealias CommitGate = (ItemBatch) -> Task<Unit>?

/**
 * [ItemCommits]' test seams: the server's state after a denial ([readBack]), a commit's answer held ([gate]), how long
 * a give-back waits for its check of the list, and a tap on Undo for what follows a refused change ([checkSeconds]).
 */
internal class CommitSeams(
    val readBack: ReadBack? = null,
    val gate: CommitGate? = null,
    val checkSeconds: Long = CHECK_SECONDS,
)

/**
 * What goes with a write: [was], as [Wanted.was], and its note [id] in the [history] of its open list, if any, which
 * is told when the write landed or failed, also when it is then sent again, and of that (M3-04.2). [step]: the Undo or
 * Redo that it is, if its denial is to be told of as such: when it deletes the item (M3-26). [unsure]: it is the Undo
 * of a removal while the phone's copy has the item, maybe only as its listener has not heard that the removal landed
 * (M2-379). [planned]: on what it was.
 */
internal class Noted(
    val was: Instant?,
    private val history: OpenHistory? = null,
    private val id: String = "",
    val step: RefusedStep? = null,
    val unsure: Boolean = false,
    val planned: Planned = Planned.Copy,
) {
    /** It was queued for the [time]th time, the first time 1. */
    fun queued(time: Int) {
        if (time > 1 || unsure) history?.resent(id)
    }

    fun answered(landed: Boolean) {
        if (landed) history?.waits?.landed(id) else history?.denied(id)
    }

    /**
     * It was denied, and what follows is not known till [checked]: the server is read, or it is held behind its item's
     * or its list's denied create. An Undo waits for that (M2-321, M2-321.1).
     */
    fun checking() {
        history?.waits?.checking(id)
    }

    fun checked() {
        history?.waits?.checked(id)
    }

    fun refused(kind: DeniedWrite) {
        if (kind == DeniedWrite.ListFull) history?.denied(id, full = true)
    }

    /** It removed the item, and the check found none: it may have landed (M2-379.1). */
    fun gone() {
        history?.resent(id, gone = true)
    }

    /** The user is told that it is lost, so not once more by the next tap on Undo or Redo. */
    fun told() {
        if (step != null) history?.denied(id, stepped = true)
    }
}

/**
 * The item writes of [FirestoreItems] (M2.md L2), each noted in a [ChangeRecord], and what follows a denial (M2-20.2):
 * M2-06's [CountedWrites.classify] on the list and item read in a transaction, whose reads skip the phone's copy and
 * so this client's pending writes ([ServerView]), then a drop, a resend or an [ItemDenial] on the session
 * ([CountedWrites.after]). M2-20.4.1: a tick or edit denied while this client's own create of its item is denied is
 * held ([DeniedCreates]), not read back nor classified, and planned again on the item once it exists
 * ([CountedWrites.replay]), or dropped with the create, whose item then shows no "removed". M2-20.4.2: every tick or
 * edit's answer is noted ([DeniedCreates.answered]), so a create found on the server by its read-back gives back once
 * the ticks and edits queued before are answered. #1137: a denied write whose read-back finds the list read-only for
 * this app (LIST-01.8) is not resent and gives nothing back; what is dropped so is told of. #1326, #1327: a give-back
 * that comes later than such a read-back reads the list again first ([checkedBack]). M2-128.4.1: whatever is denied
 * while this client's create of its list is denied is held first ([DeniedLists], [HeldChange]). M2-128.4.2.2.5: a
 * change of an item that the phone's copy lacks for that is held as if denied, not sent ([hold]), and the session's
 * [KeptLists] is told of every change and of its end. Only while the process lives: a write queued before a restart is
 * resent by Firestore, unseen here, and checked at the next start (M2-213): the session's record holds it till it
 * landed or what follows its denial is done, and what is told of till its message was shown ([ItemDenial.onShown],
 * M2-213.4). [classified], [seams]: the tests' seams.
 */
internal class ItemCommits(
    private val session: FirestoreSession,
    private val auth: FirebaseAuth,
    private val classified: (DeniedWrite) -> Unit,
    val seams: CommitSeams = CommitSeams(),
) {
    val record = ChangeRecord()
    private val creates = DeniedCreates<Sent> { it.noted.checked() }

    /** The ticks and unticks queued and not answered yet. */
    private val ticks = CopyOnWriteArrayList<Sent>()

    /** The ticks and unticks given back, whose check is not answered yet ([checkedBack]). */
    private val inCheck = CopyOnWriteArrayList<Sent>()

    /** How many removals were queued till now, one sent again too: the phone's copy lacks their items (M2-407). */
    val removals get() = removed.get()
    private val removed = AtomicInteger()

    /** Whether the item of a list, by their ids, waits for its add ([DeniedCreates.waiting]). */
    val waiting: (String, String) -> Boolean = creates::waiting

    /**
     * The item write of [batch] on its item with [fields], stamped by [uid], and, when it counts something, the list's
     * counter update (M2.md L2): the add, a Save's edit and flip, a tick, a delete and an Undo. Queued, not awaited, or
     * held ([hold], by [Noted.planned]), or only numbered ([Planned.Copied]); throws IllegalStateException on the
     * instance a sign-out terminated. An Undo that is [Noted.unsure] is followed as if its first send was denied, sent
     * 0 times (M2-379): the server is read, also later when there is no connection, and the item is created when it is
     * not there; a tick or edit denied till then is held. When the app ends before, the next start tells of it; on a
     * terminated instance it is dropped, and nothing is thrown.
     */
    fun commit(
        listId: String,
        batch: ItemBatch,
        fields: Map<String, Any?>,
        uid: String,
        noted: Noted,
    ) {
        val number = record.note(listId, batch.change)
        session.deniedLists.changed(number)
        val unconfirmed = batch.write == ItemWrite.Create && fields[CREATED_AT] !is Instant // the server is to set it
        session.keptLists.changed(listId, number, batch.change, itemOf(batch.change, fields, uid), unconfirmed)
        when (batch.write) {
            ItemWrite.Create -> creates.sent(listId, batch.change.itemId, number)
            ItemWrite.Update -> creates.updateSent(listId, number, batch.change)
            ItemWrite.Delete -> Unit
        }
        val sent = Sent(listId, batch, fields, uid, number, if (noted.unsure) 0 else 1, noted)
        val db = session.firestore()
        when {
            noted.unsure -> {
                sent.entry = session.queued?.queued(listId, batch.change.itemId, Wanted.by(batch.change, noted.was))
                noted.answered(landed = false) // no step till it is sent, so a tap on Undo waits for the check
                denied(sent, db)
            }

            noted.planned == Planned.Kept && hold(sent, db) -> {
                checkedBack(sent, db, creates.answered(listId, batch.change.itemId, number))
            }

            noted.planned == Planned.Copied -> {
                if (!hold(sent, db)) {
                    session.keptLists.settled(listId, number, landed = false)
                    session.queued?.unsent(listId, batch.change.itemId, Wanted.by(batch.change))
                }
                checkedBack(sent, db, creates.answered(listId, batch.change.itemId, number))
            }

            else -> {
                queue(sent)
            }
        }
    }

    /**
     * Whether [sent] is held as if [denied], not queued: the server would refuse it, and it would change the counts of
     * a list sent again that is still empty in the copy, which the home shows. Else its item is on the server, or gone.
     * One the copy has already ([Planned.Copied]) is held too when it can be: its entry in the session's record takes
     * the place of that of the change it takes back, which is given back no more, and is forgotten once it is itself.
     * When it is only numbered, that change's own entry stays till its check is answered, but wants this one's have.
     */
    private fun hold(
        sent: Sent,
        db: FirebaseFirestore,
    ): Boolean {
        val change = sent.batch.change
        sent.noted.checking() // a tap on Undo waits for it, as for a denied one
        sent.unsent = true // before anything can give it back
        val held =
            session.deniedLists.changeDenied(sent.listId, sent.number, Held(sent, db)) == ListDenial.Held ||
                (
                    sent.batch.write == ItemWrite.Update &&
                        creates.updateDenied(sent.listId, sent.number, change, sent) == UpdateDenial.Held
                )
        if (held) {
            sent.entry = session.queued?.queued(sent.listId, change.itemId, Wanted.by(change, sent.noted.was))
            sent.noted.answered(landed = false)
        } else {
            sent.unsent = false
            sent.noted.checked()
        }
        return held
    }

    /**
     * [sent] queued; once answered: a create gives back what it held ([back]), a denial is [denied], else [lost]; a
     * tick or edit's answer is then noted ([DeniedCreates.answered]).
     */
    private fun queue(sent: Sent) {
        val batch = sent.batch
        val db = session.firestore()
        val commit = sent.batchOn(session, db).commit()
        if (batch.write == ItemWrite.Delete) removed.incrementAndGet() // after it: who reads this finds it queued
        val tick = sent.takeIf { batch.change is ItemChange.SetHave }?.also(ticks::add)
        sent.entry = session.queued?.queued(sent.listId, batch.change.itemId, Wanted.by(batch.change, sent.noted.was))
        sent.noted.queued(sent.sends)
        val gate = seams.gate?.invoke(batch)
        session.awaitedAtSignOut(gate?.continueWithTask { commit } ?: commit) { done ->
            tick?.let(ticks::remove)
            sent.noted.answered(done.isSuccessful)
            if (done.isSuccessful) session.keptLists.settled(sent.listId, sent.number, landed = true)
            if (done.isSuccessful && batch.write == ItemWrite.Delete) session.followed(sent.entry)
            when {
                done.isSuccessful -> (batch.change as? ItemChange.Create)?.let { back(sent, db, it.have) }
                done.exception.isDenial() -> denied(sent, db)
                else -> lost(sent)
            }
            if (batch.write == ItemWrite.Update) { // M2-20.4.2: it may end found creates' wait, guarded as a give-back
                val backs = creates.answered(sent.listId, batch.change.itemId, sent.number)
                checkedBack(sent, db, backs, own = done.isSuccessful)
            }
        }
    }

    /** [sent], denied on [db]: held while its list's own create is denied, else [follow]ed, [lost] or told of. */
    private fun denied(
        sent: Sent,
        db: FirebaseFirestore,
    ) {
        val held = Held(sent, db)
        sent.noted.checking()
        when (session.deniedLists.changeDenied(sent.listId, sent.number, held)) {
            ListDenial.Held -> Unit
            ListDenial.Lost -> held.lost()
            ListDenial.Dropped -> lost(sent)
            ListDenial.Classify -> follow(sent, db, landed = false)
        }
    }

    /**
     * [sent], denied: the server's state read and classified with this client's later change of its item, then what
     * [CountedWrites.after] says: a Show is told of ([FirestoreSession.told]) before it is [classified]. A denied read
     * is a list this client cannot read; one that fails otherwise (no connection) is made again, and when it is never
     * answered, the change is told of as not saved ([readBack], M2-322); one held here ([hold]) never landed, so its
     * read-back is never late. M2-20.4.1: a create's denial is noted first; a held tick or edit is not read back
     * ([DeniedCreates.updateDenied]). M2-128.4.1: nor is anything on a new list that just [landed], known to be empty:
     * each read-back is a transaction on the one list doc that the resends keep changing, and most items of a long
     * list were lost, unseen (R1-03 of #1393).
     */
    private fun follow(
        sent: Sent,
        db: FirebaseFirestore,
        landed: Boolean,
    ) {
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
        if (landed) {
            if (session.current(auth, sent.uid, db)) classified(answer(sent, NEW_LIST, db, quiet)) else lost(sent)
            return sent.noted.checked()
        }
        val readBack = seams.readBack ?: session::serverView
        session.readBack(auth, sent.uid, db, { readBack(db, sent.listId, itemId) }) { read, late ->
            if (read == null) {
                lost(sent)
            } else {
                val kind = answer(sent, seen(read, quiet), db, quiet, sent.batch.change.takeIf { late && !sent.unsent })
                if (kind == DeniedWrite.Benign && sent.batch.write == ItemWrite.Delete) sent.noted.gone()
                classified(kind)
            }
            sent.noted.checked() // once it was sent again: a tap that waits may go on in place
        }
    }

    /**
     * [sent], denied, classified on [server] and followed as [CountedWrites.after] says; an ItemRemoved is not told of
     * when [quiet]. The delete of an Undo or Redo ([Noted.step]) is told of, not sent again (M3-26). A denied create
     * whose item is there (Benign) is found ([DeniedCreates.found]): it gives back what it held at once, or once the
     * ticks and edits it waits for are answered, or, on a list read-only for this app, drops it; one not resent is
     * [lost]. What is followed so leaves the record, a resend having its own entry and a found create in [back], but
     * what is told of only once its message was shown, a lost add with all of its item (M2-213.4). So a [quiet] one
     * whose entry was marked for that add stays, also when it is dropped or sent again; its resend's own entry goes as
     * any other.
     */
    private fun answer(
        sent: Sent,
        server: ServerView,
        db: FirebaseFirestore,
        quiet: Boolean,
        late: ItemChange? = null,
    ): DeniedWrite {
        val itemId = sent.batch.change.itemId
        val later = record.after(sent.listId, itemId, sent.number)
        val kind = CountedWrites.classify(sent.batch, server, later)
        sent.noted.refused(kind)
        val readable = server as? ServerView.Readable
        val stepped = sent.noted.step != null
        val after = CountedWrites.after(kind, sent.sends, readable?.editable == true, late, stepped)
        val told = after == AfterDenial.Show && !(quiet && kind == DeniedWrite.ItemRemoved)
        if (told) sent.tell(session, kind, inCheck)
        val resent = after == AfterDenial.Resend && readable != null && resend(sent, readable.have, later)
        val create = sent.batch.write == ItemWrite.Create
        val found = readable?.takeIf { create && kind == DeniedWrite.Benign }
        if (found != null) { // before it is settled, so that the screen shows them all along
            sent.restore(session, found, record, racing = sent.isBehind(ticks)) { batch, fields ->
                session.hasRoom(sent.listId, itemId) { sent.refused(session, inCheck) } &&
                    queued { commit(sent.listId, batch, fields, sent.uid, Noted(found.item?.updatedAt)) }
            }
        }
        session.keptLists.denied(sent.listId, sent.number, sent.batch.change, kind.takeUnless { resent })
        if (found != null) {
            back(sent, db, found.have, found.editable) // with its entry
        } else {
            if (create && !resent) lost(sent)
            if (!told) sent.forget(session, inCheck)
        }
        return kind
    }

    /**
     * [sent] planned again on [have], the server's item (null: not there), and queued under its change's number; not
     * when the server holds it already. A create names no adder but the caller ([UndoAdder.resent]); an edit only the
     * fields this client did not edit again since ([later], [CountedWrites.unrestated]; M2-79.1). Whether it was
     * queued; with no room for it on the phone it is told of instead (M2-372), and marked by [Sent.refused].
     */
    private fun resend(
        sent: Sent,
        have: Boolean?,
        later: LaterChanges,
    ): Boolean {
        val again = CountedWrites.batch(CountedWrites.unrestated(sent.batch.change, later), have) ?: return false
        val room = session.hasRoom(sent.listId, again.change.itemId) { sent.refused(session, inCheck) }
        val adder = UndoAdder.resent(sent.fields[CREATED_BY] as? String, sent.uid, sent.sends)
        val keys = (again.change as? ItemChange.Edit)?.fields?.map { it.key }
        val fields =
            when {
                again.write == ItemWrite.Create -> sent.fields + (CREATED_BY to adder)
                keys != null -> sent.fields.filterKeys { it in keys }
                else -> sent.fields
            }
        return room && queued { queue(sent.copy(batch = again, fields = fields, sends = sent.sends + 1)) }
    }

    /**
     * [create], this client's create, is on the server with [have]: committed (M2-20.4.1), or found by its read-back
     * (M2-20.4.2, [DeniedCreates.found]), which also read whether the list is [editable]: what it held, given back now
     * if due, but a flip never sent only once the item was read again ([checkedBack]). #1137: on a list read-only for
     * this app a change not answered yet is no longer held, so its own denial is read back. The entry of [create]
     * leaves the record after that: it may have taken the place of that of a change it held.
     */
    private fun back(
        create: Sent,
        db: FirebaseFirestore,
        have: Boolean?,
        editable: Boolean? = null,
    ) {
        val (listId, itemId) = create.listId to create.batch.change.itemId
        val held =
            if (editable == true) {
                creates.found(listId, itemId, create.number, have)
            } else {
                creates.back(listId, itemId, create.number)
            }
        val backs = listOf(GivenBack(have, held))
        // a flip never sent: the item may have been read too early for it
        val unsent = held.any { (sent, change) -> sent.unsent && change is ItemChange.SetHave }
        if (editable == null || (editable && unsent)) return checkedBack(create, db, backs, own = true)
        giveBack(Due(create, db, backs, own = true), backs, editable)
    }

    /**
     * #1326, #1327: [backs], due later than the read-back of their create, given back once the list was read again, as
     * a newer app may have written it since. Planned on the item as read then, if still there, so a tick the server
     * holds by now is neither sent nor told of; one denied that changed nothing on the item before is left out, as it
     * would undo another phone's. Not one held here and never sent ([hold]): an older tick of this phone may have
     * landed since the item was found (R1-04 of #1590), so only the item as read now may show that it is not needed,
     * and not while such a tick is on its way as it is read, which may land after (R1-02 of #1754): else it is sent
     * ([GivenBack.sure]). When the read fails or takes over [CHECK_SECONDS] (no connection) the phone's copy of the
     * list decides, as for any change made offline, and such a tick may be told of; with no copy, or on a list being
     * deleted, they are sent, and the denial tells of the lost list. Till then they are in memory only, as while held:
     * not shown, not queued, but waited for by a sign-out (M2-323) and still in the record; so is the entry of [by]
     * when it is due to leave with them ([own]): it landed or was found.
     */
    private fun checkedBack(
        by: Sent,
        db: FirebaseFirestore,
        backs: List<GivenBack<Sent>>,
        own: Boolean = false,
    ) {
        val all = Due(by, db, backs, own)
        val sure = backs.map { back -> back.sure(Sent::unsent) }
        val due = CountedWrites.replayed(sure).map { (sent, _) -> sent }
        session.keptLists.leftOut(by.listId, all.held.map { it.number }, due.map { it.number })
        if (due.isEmpty() || !session.current(auth, by.uid, db)) return all.followed(session, inCheck)
        inCheck += due.filter { it.batch.change is ItemChange.SetHave }
        val racing = due.filter { it.unsent && it.isBehind(ticks) }
        val readBack = seams.readBack ?: session::serverView
        val check = started { readBack(db, by.listId, by.batch.change.itemId) }
        var now = sure
        val editable =
            Tasks.withTimeout(check, seams.checkSeconds, TimeUnit.SECONDS).continueWithTask { read ->
                if (read.isSuccessful) {
                    val server = read.result as? ServerView.Readable
                    server?.have?.let { have ->
                        now =
                            sure.map { back ->
                                val changes = back.changes.filter { (sent, _) -> sent in due }
                                GivenBack(if (changes.any { (sent, _) -> sent in racing }) back.have else have, changes)
                            }
                    }
                    Tasks.forResult(server?.editable != false)
                } else {
                    started { session.list(by.listId).get(Source.CACHE) }
                        .continueWith { !it.isSuccessful || ListSchema.editable(ListDocs.schemaVersion(it.result)) }
                }
            }
        session.awaitedAtSignOut(editable) { giveBack(all, now, editable = it.result) }
    }

    /**
     * M2-20.4.1: [backs] of [all], the ticks and edits of an item held while this client's creates of it were denied,
     * less what a later one changes again ([DeniedCreates.back], and since then by the [record]), once the item is on
     * the server: each create's planned again on its have in the order they were made, the oldest create first
     * ([CountedWrites.replayed]), and queued, each under its own number as a resend, an edit with only the fields it
     * still sets; only for the user of [Due.by], who made them, on [Due.db], the instance they were queued on. #1137:
     * on a list not [editable] by this app none is queued, and each is told of as dropped, as is one the phone has no
     * room for. Then [all] leaves the record, as each queued again has its own entry; once the message was shown, if it
     * is told of (M2-213.4).
     */
    private fun giveBack(
        all: Due,
        backs: List<GivenBack<Sent>>,
        editable: Boolean,
    ) {
        val (listId, itemId) = all.by.listId to all.by.batch.change.itemId
        val planned = CountedWrites.replayed(backs) { record.after(listId, itemId, it.number) }
        session.keptLists.leftOut(
            listId,
            backs.flatMap { it.changes }.map { it.first.number },
            planned.map { it.first.number },
        )
        val due = if (session.current(auth, all.by.uid, all.db)) planned else emptyList()
        val shown by lazy { session.refused(all.entries) }
        val (gone, again) = // the lost ones marked first, as one queued takes the place of what is not (M2-213.4)
            due.partition {
                if (!editable) session.told.tryEmit(ItemDenial(listId, itemId, DeniedWrite.Rejected, onShown = shown))
                !editable || !session.hasRoom(listId, itemId) { shown }
            }
        gone.forEach { (sent, _) -> lost(sent) }
        for ((sent, batch) in again) {
            val edit = batch.change as? ItemChange.Edit
            val fields =
                edit?.fields?.map { it.key }?.let { keys -> sent.fields.filterKeys { it in keys } } ?: sent.fields
            if (!queued { queue(sent.copy(batch = batch, fields = fields, sends = sent.sends + 1)) }) break
        }
        all.followed(session, inCheck)
    }

    /** [sent] will not be sent again; when a create, its item is not there by it, so what it held is dropped. */
    private fun lost(sent: Sent) {
        session.keptLists.lost(sent.listId, sent.number, sent.batch.change)
        if (sent.batch.write == ItemWrite.Create) creates.gone(sent.listId, sent.batch.change.itemId, sent.number)
        sent.noted.checked()
    }

    /** [sent], denied on [db] behind its new list's own create, or held as if so ([hold]). */
    private inner class Held(
        private val sent: Sent,
        private val db: FirebaseFirestore,
    ) : HeldChange {
        override fun back(landed: Boolean) = follow(sent, db, landed)

        /**
         * An add not deleted since is told of as [DeniedWrite.Rejected], so the message counts it beside the list; not
         * its ticks and edits, as for a lost add on any list (R1-02 of #1393). With no room on the phone now it is
         * [ItemDenial.noRoom], whatever its list was lost for: the add is then followed by no read, which writes
         * (M2-372.2). The denial of the list itself still can be, when it was refused for good.
         */
        override fun lost() {
            val itemId = sent.batch.change.itemId
            val wanted = !record.after(sent.listId, itemId, sent.number).deleted // undone since: the Undo is told of
            if (sent.batch.write == ItemWrite.Create && wanted && session.current(auth, sent.uid, db)) {
                val room = session.hasRoom(sent.listId, itemId) { sent.refused(session, inCheck) }
                if (room) sent.tell(session, DeniedWrite.Rejected, inCheck)
            }
            lost(sent)
        }

        override fun dropped() = sent.noted.checked()
    }

    /**
     * What is given back in [backs] now that [by] was answered, queued on [db]: all that was [held]. [own]: the entry
     * of [by] is followed with them, as it may have taken the place of theirs.
     */
    private class Due(
        val by: Sent,
        val db: FirebaseFirestore,
        backs: List<GivenBack<Sent>>,
        val own: Boolean,
    ) {
        val held = backs.flatMap { it.changes }.map { (sent, _) -> sent }

        /** Theirs in the record as it is now, with those that took their place during the check ([Sent.taken]). */
        val entries get() = held.flatMap { it.taken + it.entry } + by.entry.takeIf { own }

        /** All was sent again, left out or told of: it leaves the record, unless marked, and no Undo waits for it. */
        fun followed(
            session: FirestoreSession,
            inCheck: MutableList<Sent>,
        ) {
            inCheck -= held.toSet()
            held.forEach { it.followed(session) }
            if (own) by.forget(session, inCheck)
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
        val noted: Noted,
    ) {
        var entry: String? = null // in the session's record, once queued; a copy sent again gets its own
        val taken = CopyOnWriteArrayList<String>() // the entries that took its place ([forget], [refused])
        var unsent = false // held here instead ([hold]); not a copy sent again

        /** Its write and, when it counts something, that of the list, as one batch of [db], not queued yet. */
        fun batchOn(
            session: FirestoreSession,
            db: FirebaseFirestore,
        ): WriteBatch {
            val ref = session.items(listId).document(batch.change.itemId)
            val stamped = fields + ItemPayloads.stamp(uid)
            val write = db.batch()
            when (batch.write) {
                ItemWrite.Create -> write.set(ref, stamped.toFirestore())
                ItemWrite.Update -> write.update(ref, stamped.toFirestore())
                ItemWrite.Delete -> write.delete(ref)
            }
            batch.countedItem?.let { counted ->
                write.update(session.list(listId), ItemPayloads.counts(batch, counted).toFirestore())
            }
            return write
        }

        /**
         * It found its item as [server] says: when it is the Undo of a removal, on a list still kept since the server
         * refused it, what the item lacks of this phone's changes, by the [record], is sent by [send], till one is not
         * ([CountedWrites.restored], M2-128.4.2.2.7), as its first add was without the ticks and names held here
         * since, and an older change may be refused with nobody told. On any other list nothing is (M2-379).
         */
        fun restore(
            session: FirestoreSession,
            server: ServerView.Readable,
            record: ChangeRecord,
            racing: Boolean,
            send: (ItemBatch, Map<String, Any?>) -> Boolean,
        ) {
            val there = server.item.takeIf { server.editable && listId in session.keptLists.kept.value } ?: return
            val wanted = itemOf(batch.change, fields, uid)
            val mine = record.after(listId, there.id, 0)
            val later = record.afterRemoval(listId, there.id, number)
            for (again in CountedWrites.restored(wanted, there, mine, later, racing)) {
                val edit = again.change as? ItemChange.Edit
                val payload =
                    edit?.let { ItemPayloads.edit(it.fields, wanted.fields) } ?: ItemPayloads.have(wanted.have)
                if (!send(again, payload)) return
            }
        }

        /** Whether one of the [ticks] on their way is of its item and was made before it, and so may still land. */
        fun isBehind(ticks: List<Sent>) = ticks.any { it.isOfItemOf(this) && it.number < number }

        fun isOfItemOf(other: Sent) = listId == other.listId && batch.change.itemId == other.batch.change.itemId

        /**
         * It landed or was followed: its entry leaves the record, unless marked. That of an edit took the place of that
         * of a flip of its item still [inCheck], and wants its have: it leaves with that flip (R2-01 of #1817).
         */
        fun forget(
            session: FirestoreSession,
            inCheck: List<Sent>,
        ) {
            val flips = replaced(inCheck)
            flips.forEach { it.taken += listOfNotNull(entry) }
            if (flips.isEmpty()) session.settled(entry)
        }

        /** The flips [inCheck] whose place in the record its entry took, when it is an edit. */
        private fun replaced(inCheck: List<Sent>) =
            if (batch.change is ItemChange.Edit) inCheck.filter { it.isOfItemOf(this) } else emptyList()

        /** It was held and is sent again or left out now: it leaves the record, and no Undo waits for it. */
        fun followed(session: FirestoreSession) {
            (taken + entry).forEach(session::settled)
            noted.checked()
        }

        /**
         * The user is told that it is lost as [kind] says. It leaves the record once that was shown, an add with all of
         * its item (M2-213.4).
         */
        fun tell(
            session: FirestoreSession,
            kind: DeniedWrite,
            inCheck: List<Sent>,
        ) {
            noted.told()
            val stale = noted.step.takeIf { kind == DeniedWrite.Stale }
            session.told.tryEmit(ItemDenial(listId, batch.change.itemId, kind, stale, refused(session, inCheck)))
        }

        /**
         * Marks it in the record, an add with all of its item, as lost: what forgets it once that was shown. A flip
         * still [inCheck] whose place its entry took is not lost: it gets an entry of its own, which leaves with it.
         */
        fun refused(
            session: FirestoreSession,
            inCheck: List<Sent>,
        ): () -> Unit {
            if (batch.write == ItemWrite.Create) return session.refused(listId, batch.change.itemId)
            val flips = replaced(inCheck)
            val apart = entry?.takeIf { flips.isNotEmpty() }?.let { session.queued?.haveApart(it) }
            flips.forEach { it.taken += listOfNotNull(apart) }
            return session.refused(listOf(entry))
        }
    }
}

/**
 * Whether [read], made for [uid] on [db], says what the server holds: it was [answered], and no other user signed in
 * nor did a sign-out come between (the instance of the read is no longer the session's).
 */
internal fun FirestoreSession.follows(
    read: Task<*>,
    auth: FirebaseAuth,
    uid: String,
    db: FirebaseFirestore,
): Boolean = read.answered() && current(auth, uid, db)

/** Whether [uid] is still signed in, on the same instance [db]: no sign-out came between. */
internal fun FirestoreSession.current(
    auth: FirebaseAuth,
    uid: String,
    db: FirebaseFirestore,
): Boolean = auth.currentUser?.uid == uid && holds(db)

/** The item of [change] as [KeptLists.changed] takes it: with what [fields], the write's, set; [uid] made it now. */
private fun itemOf(
    change: ItemChange,
    fields: Map<String, Any?>,
    uid: String,
): ListItem {
    val now = Instant.now()
    return ListItem(
        id = change.itemId,
        name = (fields[ItemField.Name.key] as? String).orEmpty(),
        have = fields[HAVE] == true,
        releaseYear = fields[ItemField.ReleaseYear.key] as? Int,
        reReleaseYear = fields[ItemField.ReReleaseYear.key] as? Int,
        createdBy = fields[CREATED_BY] as? String,
        createdAt = fields[CREATED_AT] as? Instant ?: now,
        updatedAt = now,
        updatedBy = uid,
    )
}

/** Tells [KeptLists] of the end of [change], numbered [number] and denied as [kind]; null: it is sent again. */
private fun KeptLists.denied(
    listId: String,
    number: Long,
    change: ItemChange,
    kind: DeniedWrite?,
) = when (kind) {
    null -> Unit
    DeniedWrite.Benign, DeniedWrite.Superseded -> settled(listId, number, landed = false)
    else -> lost(listId, number, change)
}

/** Tells [KeptLists] that the changes numbered [held], but for [due], are not needed. */
private fun KeptLists.leftOut(
    listId: String,
    held: List<Long>,
    due: List<Long>,
) = (held - due.toSet()).forEach { settled(listId, it, landed = false) }

/** What the last [read]-back says; [quiet]: the add before it was lost, so when unanswered its item is not there. */
private fun seen(
    read: Task<ServerView>,
    quiet: Boolean,
): ServerView =
    when {
        read.isSuccessful -> read.result
        read.exception.isDenial() -> ServerView.Unreadable
        quiet -> NEW_LIST
        else -> ServerView.Unanswered
    }

/** Whether [write] queued; false on the instance a sign-out terminated (nothing in it suspends). */
private inline fun queued(write: () -> Unit): Boolean =
    try {
        write()
        true
    } catch (expected: IllegalStateException) {
        false
    }

/** Whether the server answered [this] read, with a denial too; not when it failed otherwise (no connection). */
internal fun Task<*>.answered() = isSuccessful || exception.isDenial()

internal fun Exception?.isDenial() = this is FirebaseFirestoreException && code == Code.PERMISSION_DENIED

/** A list whose create just landed, and any item on it. */
private val NEW_LIST = ServerView.Readable(0, null)

private const val ITEM_COUNT = "itemCount"

/** R1-01 of #1363: how long a give-back waits for its check; a transaction with no connection retries for some 8 s. */
private const val CHECK_SECONDS = 3L

/**
 * The list's `itemCount`, whether this app may write it (its `schemaVersion`, #1137) and the item in one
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
    return db.transaction<ServerView> { tx ->
        val doc = tx.get(list)
        if (!doc.exists() || doc.getBoolean("deleting") == true) {
            ServerView.Unreadable
        } else {
            val there = tx.get(item).takeIf { it.exists() }
            val have = there?.let { it.getBoolean(HAVE) ?: false }
            val editable = ListSchema.editable(ListDocs.schemaVersion(doc))
            ServerView.Readable((doc.getLong(ITEM_COUNT) ?: 0L).toInt(), have, editable, there?.let(::item))
        }
    }
}
