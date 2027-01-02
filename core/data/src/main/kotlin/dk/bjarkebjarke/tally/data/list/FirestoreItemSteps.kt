package dk.bjarkebjarke.tally.data.list

import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.DocumentSnapshot.ServerTimestampBehavior.NONE
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code
import com.google.firebase.firestore.QuerySnapshot
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.household.started
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.data.session.NoRoomException
import dk.bjarkebjarke.tally.data.session.hasRoom
import dk.bjarkebjarke.tally.data.shape.ItemPayloads
import dk.bjarkebjarke.tally.data.shape.NewItem
import dk.bjarkebjarke.tally.data.shape.Sentinel
import dk.bjarkebjarke.tally.domain.list.HandMove
import dk.bjarkebjarke.tally.domain.list.HandOrder
import dk.bjarkebjarke.tally.domain.list.HistoryChange
import dk.bjarkebjarke.tally.domain.list.HistoryStep
import dk.bjarkebjarke.tally.domain.list.ItemBatch
import dk.bjarkebjarke.tally.domain.list.ItemStep
import dk.bjarkebjarke.tally.domain.list.ItemSteps
import dk.bjarkebjarke.tally.domain.list.ItemValues
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.OpenHistory
import dk.bjarkebjarke.tally.domain.list.RefusedStep
import dk.bjarkebjarke.tally.domain.list.StepPlan
import dk.bjarkebjarke.tally.domain.list.StepTap
import dk.bjarkebjarke.tally.domain.list.StepWaits
import dk.bjarkebjarke.tally.domain.list.TallyList
import dk.bjarkebjarke.tally.domain.list.Wanted
import dk.bjarkebjarke.tally.domain.list.moved
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant
import kotlin.time.Duration.Companion.seconds

/**
 * What a write does: [change] of [item], the phone's copy it was planned on (null: not there), which [undoes] or
 * [redoes] a step; [was]: as [Wanted.was], for an edit.
 */
internal class Made(
    val item: ListItem?,
    val change: HistoryChange,
    val was: Instant? = null,
    val undoes: String? = null,
    val redoes: String? = null,
    val tap: StepTap? = null,
) {
    /** On what it was planned: also a Save, a tick or a removal of an item that the copy lacks ([keptItem]). */
    var planned = Planned.Copy

    /** An Undo whose item the copy has, maybe wrongly: the server is read before it is sent ([Noted.unsure]). */
    var unsure = false

    /** The Undo or Redo it is, when that deletes the item: refused, it is not sent again (M3-26). */
    val step get() = tap?.takeIf { change is HistoryChange.Remove }?.let { RefusedStep(item?.name.orEmpty(), it.redo) }
}

/**
 * [ItemSteps] over Firestore (M3-04.4): [commit] notes each item write of [FirestoreItems] in the session's
 * [OpenHistory] of its list, and a tap plans the reverse there and sends it as the same batches ([ItemCommits], which
 * tells it of denials). What the history needs in order comes on the main thread, as Firestore's callbacks do: the
 * snapshots, the answer of the copy that settles a write, and the read a tap plans on, so nothing comes between that
 * read and the batch. [FirestoreItemOrders] notes a move there too, and a tap on that writes the order document as it
 * does (M3-25.4), planned on that document; the item, for its name and whether it is there, was read just before.
 */
internal class FirestoreItemSteps(
    private val session: FirestoreSession,
    private val auth: FirebaseAuth,
    private val commits: ItemCommits,
) : ItemSteps {
    override suspend fun undo(listId: String) = tap(listId, redo = false)

    override suspend fun redo(listId: String) = tap(listId, redo = true)

    override fun offered(listId: String) = session.histories.offered(listId)

    override fun close(listId: String) = session.histories.end(listId)

    /** The list is opened: what I change in it from now on is noted, when I am signed in. */
    fun begin(listId: String) {
        auth.currentUser?.uid?.let { session.histories.begin(it, listId) }
    }

    /** [FirestoreSession.making] of the signed-in user's [change]. */
    suspend fun <T> making(
        listId: String,
        change: suspend () -> T,
    ): T = session.making(auth.currentUser?.uid, listId, change)

    /**
     * [ItemCommits.commit] of [batch], with [made] noted first when the list was opened, and the copy asked for the
     * item at once after; not one that is only numbered ([Planned.Copied]). A throw, on the instance a sign-out
     * terminated, ends the history: it holds an unsent write. When the phone has no room for it
     * ([FirestoreSession.hasRoom]) it throws a [NoRoomException] before anything is noted.
     */
    fun commit(
        listId: String,
        batch: ItemBatch,
        fields: Map<String, Any?>,
        uid: String,
        made: Made,
    ) {
        if (!session.hasRoom(listId, batch.change.itemId)) throw NoRoomException()
        val history = session.histories.of(uid, listId)?.takeIf { made.planned != Planned.Copied }
        val unnoted = Noted(made.was, step = made.step, unsure = made.unsure, planned = made.planned)
        if (history == null) return commits.commit(listId, batch, fields, uid, unnoted)
        val itemId = batch.change.itemId
        val id =
            synchronized(history) {
                history.note(itemId, made.item, made.change, made.undoes, made.redoes).also { made.tap?.wrote(it) }
            }
        try {
            val noted = Noted(made.was, history, id, made.step, made.unsure, made.planned)
            commits.commit(listId, batch, fields, uid, noted)
            val copy = session.items(listId).document(itemId).get(Source.CACHE)
            // in the turn of the answer: one turn later, snapshots from after it may have been seen
            copy.addOnCompleteListener({ it.run() }) { history.settled(id) }
        } catch (terminated: IllegalStateException) {
            session.histories.end(listId)
            history.settled(id) // a tap that waits for it goes on, and finds no history
            throw terminated
        }
    }

    /** Shows the list's history what [snap] holds of the items it asks for; no other item is read (M2-129). */
    fun seen(
        listId: String,
        snap: QuerySnapshot,
    ) {
        session.histories.of(auth.currentUser?.uid, listId)?.seen { ids ->
            if (ids.isEmpty()) emptyList() else snap.filter { it.id in ids }.mapNotNull(::item)
        }
    }

    /**
     * One step, once all that I began before the tap is noted ([StepTap.begun]); planned again when a write of mine, or
     * the denial of one, came while the copy was read. It waits for a denied write being checked or held while that can
     * change which step is next, some 3 s at most each time (M2-321), and as long for the add of a moved item that is
     * sent again (M3-25.5). It goes on past each step with nothing left ([StepTap.skips], M3-28.1), in turn with other
     * taps.
     */
    private suspend fun tap(
        listId: String,
        redo: Boolean,
    ): ItemStep {
        val uid = auth.currentUser?.uid
        val history = session.histories.of(uid, listId)
        val tap = history?.let { StepTap(it, redo) }
        tap?.begun()
        var answer: ItemStep? = null
        while (answer == null) {
            val ready = tap == null || history.ready(tap, commits.seams.checkSeconds)
            val step =
                suspend {
                    val copy = uid?.let { cached { session.list(listId) } }
                    val list = copy?.let(ListDocs::toList)?.takeUnless(TallyList::deleting)
                    when {
                        uid == null || list == null -> ItemStep.Failed
                        !list.editable -> ItemStep.ReadOnly
                        tap == null || session.histories.of(uid, listId) !== history -> ItemStep.Nothing
                        !ready -> ItemStep.Failed
                        else -> history.tried(tap, list, hasHandOrder(copy))
                    }
                }
            answer = if (tap == null) step() else tap.inTurn(step)
        }
        return tap?.skipped?.answer(answer) ?: answer
    }

    /**
     * [take], on the main thread with the copy's answer, for a move that on the order document, read after the item;
     * null too when what [tap] is of changed or is not known. [ordered]: the list says that it has that document, so a
     * copy without it is only behind; if not, the start was refused with its new list, and no place is as I left it.
     */
    private suspend fun OpenHistory.tried(
        tap: StepTap,
        list: TallyList,
        ordered: Boolean,
    ): ItemStep? {
        val (known, lost, step) = synchronized(this) { Triple(tap.known, tap.lost, tap.next) }
        if (!known || lost != null || step == null) {
            return (lost?.let(ItemStep::ChangedSince) ?: ItemStep.Nothing).takeIf { known }
        }
        val itemId = step.last.itemId
        val same = { session.histories.of(me, list.id) === this && isOf(step, tap) }
        return started { session.items(list.id).document(itemId).get(Source.CACHE) }
            .continueWithTask { copy ->
                val aborted = (copy.exception as? FirebaseFirestoreException)?.code == Code.ABORTED
                when {
                    !same() -> {
                        Tasks.forResult(null)
                    }

                    // as [started] answers for the instance a sign-out terminated
                    aborted -> {
                        Tasks.forResult(ItemStep.Failed)
                    }

                    step.change is HistoryChange.Move -> {
                        started { handOrderDoc(session.list(list.id)).get(Source.CACHE) }.continueWith { order ->
                            val hand = order.doc()?.data?.let(::handOrder)
                            when {
                                !same() -> null
                                hand == null && ordered -> ItemStep.Failed
                                else -> take(step, tap, list, copy.doc(), hand.placeOf(itemId))
                            }
                        }
                    }

                    else -> {
                        Tasks.forResult(take(step, tap, list, copy.doc()))
                    }
                }
            }.await()
    }

    /** Null: [tap] passes over [step]. [doc]: its item, and [place], of a move, where that is now (null: none). */
    private fun OpenHistory.take(
        step: HistoryStep,
        tap: StepTap,
        list: TallyList,
        doc: DocumentSnapshot?,
        place: String? = null,
    ): ItemStep? {
        val item = doc?.let(::item)
        val plan = plan(step, item, doc?.let(::addedAt), list.itemCount, place)
        val name = name(step.last.itemId)
        val was = doc?.let(ListDocs::written)
        val (undoes, redoes) = if (tap.redo) null to step.id else step.id to null
        val sent = { write: StepPlan.Write ->
            queued(ItemStep.Done(write.change, name), ItemStep.Failed) {
                commit(list.id, write.batch, payload(write), me, Made(item, write.change, was, undoes, redoes, tap))
            }
        }
        val put = { move: HandMove ->
            queued(ItemStep.Done(move.change, name), ItemStep.Failed) {
                if (!session.hasRoom(list.id, null)) throw NoRoomException()
                session.move(list.id, move)
                synchronized(this) { tap.wrote(moved(move, undoes, redoes)) }
            }
        }
        return when (plan) {
            is StepPlan.Write -> sent(plan)
            is StepPlan.Move -> put(plan.move)
            StepPlan.ChangedSince -> if (tap.skips(step)) null else ItemStep.ChangedSince(name)
            StepPlan.MovedSince -> if (tap.skips(step, moved = true)) null else ItemStep.MovedSince(name)
            StepPlan.ListFull -> ItemStep.ListFull
            StepPlan.NotKnown -> ItemStep.Failed
        }
    }
}

/** [change] of [listId] by [uid], of which its history knows from before it reads the copy ([StepWaits.making]). */
internal suspend fun <T> FirestoreSession.making(
    uid: String?,
    listId: String,
    change: suspend () -> T,
): T {
    val history = histories.of(uid, listId)
    return if (history == null) change() else history.waits.making(change)
}

/** Whether [tap] is still of [step], with every write settled. */
private fun OpenHistory.isOf(
    step: HistoryStep,
    tap: StepTap,
) = quiet.value && tap.known && tap.lost == null && tap.next == step

/** The place of [id] in the order document; an empty text, which is no place and not none either, without one. */
private fun HandOrder?.placeOf(id: String): String? = if (this == null) "" else place(id)

/** What the phone's copy answered; null: not there, or it failed, as for a doc it does not know. */
private fun Task<DocumentSnapshot>.doc(): DocumentSnapshot? = if (isSuccessful) result.takeIf { it.exists() } else null

/** Waits till every write is settled and the step of [tap] is known; false when that takes too long. */
private suspend fun OpenHistory.ready(
    tap: StepTap,
    limit: Long,
): Boolean {
    quiet.first { it }
    if (tap.known) return true
    tap.waiting()
    return withTimeoutOrNull(limit.seconds) { waits.changes.first { tap.known } } != null
}

private fun payload(write: StepPlan.Write): Map<String, Any?> =
    when (val change = write.change) {
        is HistoryChange.Add -> ItemPayloads.item(change.item.by(write.createdBy))
        is HistoryChange.Remove, is HistoryChange.Move -> emptyMap()
        is HistoryChange.Edit -> ItemPayloads.edit(change.fields, change.after)
        is HistoryChange.SetHave -> ItemPayloads.have(change.have)
    }

/** The server's time where this phone had only an estimate of it (OQ-37). */
private fun ItemValues.by(adder: String?) =
    fields.run { NewItem(name, have, adder, createdAt ?: Sentinel.ServerTimestamp, releaseYear, reReleaseYear) }

/** [doc]'s `createdAt` as the server set it; null while the copy holds only this phone's estimate. */
internal fun addedAt(doc: DocumentSnapshot): Instant? =
    doc.getTimestamp(CREATED_AT, NONE)?.let { ListDocs.instant(doc, CREATED_AT) }
