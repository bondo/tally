package dk.bjarkebjarke.tally.data.list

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
    /** On what it was planned: also a Save of an item that the copy lacks ([keptItem]). */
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
 * read and the batch.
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

    /** [change] of [listId], of which its history knows from before it reads the copy ([StepWaits.making]). */
    suspend fun <T> making(
        listId: String,
        change: suspend () -> T,
    ): T {
        val history = session.histories.of(auth.currentUser?.uid, listId)
        return if (history == null) change() else history.waits.making(change)
    }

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
     * change which step is next, some 3 s at most each time (M2-321). It goes on past each step with
     * nothing left ([StepTap.skips], M3-28.1), in turn with other taps.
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
                    val list = uid?.let { session.cachedList(listId) }
                    when {
                        uid == null || list == null -> ItemStep.Failed
                        !list.editable -> ItemStep.ReadOnly
                        tap == null || session.histories.of(uid, listId) !== history -> ItemStep.Nothing
                        !ready -> ItemStep.Failed
                        else -> history.tried(tap, list, uid)
                    }
                }
            answer = if (tap == null) step() else tap.inTurn(step)
        }
        return tap?.skipped?.answer(answer) ?: answer
    }

    /** [take], on the main thread with the copy's answer; null too when what [tap] is of changed or is not known. */
    private suspend fun OpenHistory.tried(
        tap: StepTap,
        list: TallyList,
        uid: String,
    ): ItemStep? {
        val (known, lost, step) = synchronized(this) { Triple(tap.known, tap.lost, tap.next) }
        if (!known || lost != null || step == null) {
            return (lost?.let(ItemStep::ChangedSince) ?: ItemStep.Nothing).takeIf { known }
        }
        return started { session.items(list.id).document(step.last.itemId).get(Source.CACHE) }
            .continueWith { copy ->
                val open = session.histories.of(uid, list.id) === this && quiet.value
                val same = open && tap.known && tap.lost == null && tap.next == step
                val doc = if (copy.isSuccessful) copy.result.takeIf { it.exists() } else null // failed: not in the copy
                when {
                    !same -> null

                    // as [started] answers for the instance a sign-out terminated
                    (copy.exception as? FirebaseFirestoreException)?.code == Code.ABORTED -> ItemStep.Failed

                    else -> take(step, tap, list, doc, uid)
                }
            }.await()
    }

    /** Null: [tap] passes over [step]. */
    private fun OpenHistory.take(
        step: HistoryStep,
        tap: StepTap,
        list: TallyList,
        doc: DocumentSnapshot?,
        uid: String,
    ): ItemStep? {
        val item = doc?.let(::item)
        val plan = plan(step, item, doc?.let(::addedAt), list.itemCount)
        val name = name(step.last.itemId)
        val was = doc?.let(ListDocs::written)
        val sent = { write: StepPlan.Write ->
            val made = Made(item, write.change, was, step.id.takeIf { !tap.redo }, step.id.takeIf { tap.redo }, tap)
            queued(ItemStep.Done(write.change, name), ItemStep.Failed) {
                commit(list.id, write.batch, payload(write), uid, made)
            }
        }
        return when (plan) {
            is StepPlan.Write -> sent(plan)

            StepPlan.ChangedSince -> if (tap.skips(step)) null else ItemStep.ChangedSince(name)

            StepPlan.ListFull -> ItemStep.ListFull

            is StepPlan.Move, StepPlan.MovedSince -> ItemStep.Failed

            // not till M3-25.3, which notes the moves
            StepPlan.NotKnown -> ItemStep.Failed // not from an OpenHistory, whose notes always answer
        }
    }
}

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
