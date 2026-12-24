package dk.bjarkebjarke.tally.testing

import dk.bjarkebjarke.tally.domain.list.HistoryChange
import dk.bjarkebjarke.tally.domain.list.HistoryStep
import dk.bjarkebjarke.tally.domain.list.ItemStep
import dk.bjarkebjarke.tally.domain.list.ItemSteps
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.OpenHistories
import dk.bjarkebjarke.tally.domain.list.OpenHistory
import dk.bjarkebjarke.tally.domain.list.OpenList
import dk.bjarkebjarke.tally.domain.list.StepPlan
import java.time.Instant

/** [ItemSteps] of [FakeItems]: of [uid], on the list [read] gives, each step a [write] at the [next] time. */
class FakeItemSteps internal constructor(
    private val uid: String,
    private val read: (String) -> OpenList.Open?,
    private val next: () -> Instant,
    private val write: (OpenList.Open) -> Unit,
) : ItemSteps {
    private val histories = OpenHistories()

    internal fun begin(listId: String) = histories.begin(uid, listId)

    internal fun of(listId: String) = histories.of(uid, listId)

    override suspend fun undo(listId: String) = tap(listId, redo = false)

    override suspend fun redo(listId: String) = tap(listId, redo = true)

    override fun offered(listId: String) = histories.offered(listId)

    override fun close(listId: String) = histories.end(listId)

    private fun tap(
        listId: String,
        redo: Boolean,
    ): ItemStep {
        val open = read(listId)
        val history = of(listId)
        val step = history?.stacks()?.next(redo)
        return when {
            open == null -> ItemStep.Failed
            !open.list.editable -> ItemStep.ReadOnly
            step == null -> ItemStep.Nothing
            else -> history.take(open, step, redo)
        }
    }

    private fun OpenHistory.take(
        open: OpenList.Open,
        step: HistoryStep,
        redo: Boolean,
    ): ItemStep {
        val id = step.last.itemId
        val item = open.items.firstOrNull { it.id == id }
        val plan = plan(step, item, item?.createdAt, open.list.itemCount)
        val name = name(id)
        return when (plan) {
            is StepPlan.Write -> {
                val now = next()
                val entry = note(id, item, plan.change, step.id.takeIf { !redo }, step.id.takeIf { redo })
                write(counted(open, id, after(item, id, plan, now), now))
                settled(entry)
                ItemStep.Done(plan.change, name)
            }

            StepPlan.ChangedSince -> {
                ItemStep.ChangedSince(name)
            }

            StepPlan.ListFull -> {
                ItemStep.ListFull
            }

            StepPlan.NotKnown -> {
                ItemStep.Failed // not from an OpenHistory, whose notes always answer
            }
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
            is HistoryChange.Add -> {
                val (name, release, reRelease) = change.item.fields
                val at = change.item.createdAt ?: now
                ListItem(id, name, change.item.have, release, reRelease, plan.createdBy, at, now, uid)
            }

            is HistoryChange.Remove -> {
                null
            }

            is HistoryChange.Edit -> {
                val (name, release, reRelease) = change.after
                item?.copy(name = name, releaseYear = release, reReleaseYear = reRelease)
            }

            is HistoryChange.SetHave -> {
                item?.copy(have = change.have)
            }
        }?.copy(updatedAt = now, updatedBy = uid)
}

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
