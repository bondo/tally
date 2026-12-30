package dk.bjarkebjarke.tally.testing

import dk.bjarkebjarke.tally.domain.list.HistoryChange
import dk.bjarkebjarke.tally.domain.list.HistoryStep
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemStep
import dk.bjarkebjarke.tally.domain.list.ItemSteps
import dk.bjarkebjarke.tally.domain.list.ItemValues
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.OpenHistories
import dk.bjarkebjarke.tally.domain.list.OpenHistory
import dk.bjarkebjarke.tally.domain.list.OpenList
import dk.bjarkebjarke.tally.domain.list.StepPlan
import dk.bjarkebjarke.tally.domain.list.StepTap
import dk.bjarkebjarke.tally.domain.list.moved
import kotlinx.coroutines.flow.first
import java.time.Instant

/** [ItemSteps] of [FakeItems]: of [uid], on the list [read] gives, each step a [write] at the [next] time. */
class FakeItemSteps internal constructor(
    private val uid: String,
    private val read: (String) -> OpenList.Open?,
    private val next: () -> Instant,
    private val write: (OpenList.Open) -> Unit,
) : ItemSteps {
    private val histories = OpenHistories()

    /** Where a move is taken back. */
    internal var orders: FakeItemOrders? = null

    internal fun begin(listId: String) = histories.begin(uid, listId)

    internal fun of(listId: String) = histories.of(uid, listId)

    override suspend fun undo(listId: String) = tap(listId, redo = false)

    override suspend fun redo(listId: String) = tap(listId, redo = true)

    override fun offered(listId: String) = histories.offered(listId)

    override fun close(listId: String) = histories.end(listId)

    private suspend fun tap(
        listId: String,
        redo: Boolean,
    ): ItemStep {
        of(listId)?.quiet?.first { it } // a tap from within a write waits for it
        val open = read(listId)
        val history = of(listId)
        return when {
            open == null -> ItemStep.Failed
            !open.list.editable -> ItemStep.ReadOnly
            history == null -> ItemStep.Nothing
            else -> history.take(open, StepTap(history, redo))
        }
    }

    private fun OpenHistory.take(
        open: OpenList.Open,
        tap: StepTap,
    ): ItemStep {
        while (true) {
            val step = tap.next
            val end =
                when {
                    step == null -> ItemStep.Nothing

                    // no order document: it stays
                    step.change is HistoryChange.Move && orders?.hand(open.list.id) == null -> ItemStep.Failed

                    else -> take(open, step, tap)
                }
            if (end != null) return tap.skipped.answer(end)
        }
    }

    /** Null: [tap] passes over [step]. */
    private fun OpenHistory.take(
        open: OpenList.Open,
        step: HistoryStep,
        tap: StepTap,
    ): ItemStep? {
        val id = step.last.itemId
        val item = open.items.firstOrNull { it.id == id }
        val plan = plan(step, item, item?.createdAt, open.list.itemCount, orders?.hand(open.list.id)?.place(id))
        val name = name(id)
        val (undoes, redoes) = if (tap.redo) null to step.id else step.id to null
        if (plan is StepPlan.Write) {
            val now = next()
            val entry = note(id, item, plan.change, undoes, redoes)
            val after = counted(open, id, after(item, id, plan, now), now)
            write(if (plan.change is HistoryChange.Edit) after.copy(list = open.list) else after)
            settled(entry)
        }
        if (plan is StepPlan.Move) {
            orders?.write(open.list.id, plan.move)
            moved(plan.move, undoes, redoes)
        }
        return when (plan) {
            is StepPlan.Write -> ItemStep.Done(plan.change, name)
            is StepPlan.Move -> ItemStep.Done(plan.move.change, name)
            StepPlan.MovedSince -> if (tap.skips(step, moved = true)) null else ItemStep.MovedSince(name)
            StepPlan.ChangedSince -> if (tap.skips(step)) null else ItemStep.ChangedSince(name)
            StepPlan.ListFull -> ItemStep.ListFull
            StepPlan.NotKnown -> ItemStep.Failed // not from an OpenHistory, whose notes always answer
        }
    }

    /** [item] with [id] after [plan] at [now]; null: removed. */
    private fun after(
        item: ListItem?,
        id: String,
        plan: StepPlan.Write,
        now: Instant,
    ): ListItem? =
        when (val change = plan.change) {
            is HistoryChange.Add -> change.item.item(id, plan.createdBy, now)
            is HistoryChange.Remove -> null
            is HistoryChange.Edit -> item?.with(change.after)
            is HistoryChange.SetHave -> item?.copy(have = change.have)
            is HistoryChange.Move -> item
        }?.copy(updatedAt = now, updatedBy = uid)
}

private fun ListItem.with(to: ItemFields) =
    copy(name = to.name, releaseYear = to.releaseYear, reReleaseYear = to.reReleaseYear)

private fun ItemValues.item(
    id: String,
    createdBy: String?,
    now: Instant,
) = ListItem(id, "", have, null, null, createdBy, createdAt ?: now, now, null).with(fields)

/**
 * [write], which makes [changes] of [itemId], [item] before it: each noted first, the Undo of a snackbar as what it
 * [undoes], and settled after. A null history: the list was never opened, so nothing is noted.
 */
internal fun OpenHistory?.noted(
    itemId: String,
    item: ListItem?,
    changes: List<HistoryChange>,
    undoes: String? = null,
    write: () -> Unit,
) {
    val entries = changes.mapNotNull { this?.note(itemId, item, it, undoes) }
    write()
    entries.forEach { this?.settled(it) }
}
