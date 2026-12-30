package dk.bjarkebjarke.tally.domain.list

import java.time.Instant

/** What others wrote to a step's item since the step (M3.md H4). */
sealed interface OthersSince {
    /** The [fields] they wrote, and whether they wrote its [have]; an add or a removal writes all. */
    data class Wrote(
        val fields: Set<ItemField> = emptySet(),
        val have: Boolean = false,
    ) : OthersSince

    /** The server has not answered and the phone's notes do not reach back to the step. */
    data object NotKnown : OthersSince

    companion object {
        val NOTHING = Wrote()
        val EVERYTHING = Wrote(ItemField.entries.toSet(), have = true)
    }
}

/** What an Undo or Redo of a [HistoryStep] does ([StepPlans.plan]). */
sealed interface StepPlan {
    /**
     * Send [batch] with an entry of [change] that names the step. [createdBy]: the adder of an item that comes back, me
     * if I added it, else null (H8); null for any other change.
     */
    data class Write(
        val batch: ItemBatch,
        val change: HistoryChange,
        val createdBy: String?,
    ) : StepPlan

    /** Send [move], which puts the item of a move back or moves it again, with an entry of its [HandMove.change]. */
    data class Move(
        val move: HandMove,
    ) : StepPlan

    /** The item of a move has another place since, whoever gave it: a message, and the step is dropped (M2.md K16). */
    data object MovedSince : StepPlan

    /** Someone changed it since and nothing of the step is left: a message, and the step is dropped (H4). */
    data object ChangedSince : StepPlan

    /** Needs a connection to see whether someone changed it since: a message, and the step stays (H4). */
    data object NotKnown : StepPlan

    /** The item cannot come back on a list of [CountedWrites.MAX_ITEMS] items: a message, and the step stays (H12). */
    data object ListFull : StepPlan
}

/** What an Undo or Redo of a step may write (M3.md H4). */
object StepPlans {
    /**
     * What others wrote to the item of [step] since it. [item] is the phone's copy (null: not there), [me] my uid and
     * [logs] the others' entries from its `since` to [item]'s last write: empty when nobody else has a log on
     * the list, null when the server has not answered or only an older lookup is there. Then the phone's own notes,
     * [noted], decide. Nobody wrote since when the item's last write is still the step's, or, without notes, when the
     * step is not confirmed yet. When someone else wrote the item last and no entry has that time (an older app
     * version), they count as having written all of it.
     */
    fun othersSince(
        step: HistoryStep,
        item: ListItem?,
        me: String,
        logs: Collection<HistoryEntry>?,
        noted: OthersSince = OthersSince.NotKnown,
    ): OthersSince {
        val at = step.since
        return when {
            item != null && item.updatedAt == at && item.updatedBy == me -> OthersSince.NOTHING
            logs == null && noted is OthersSince.Wrote -> noted
            at == null -> OthersSince.NOTHING
            logs == null -> OthersSince.NotKnown
            else -> written(logs.filter { it.itemId == step.last.itemId }, item, me, at)
        }
    }

    private fun written(
        logs: List<HistoryEntry>,
        item: ListItem?,
        me: String,
        from: Instant,
    ): OthersSince {
        val unlogged =
            item != null && item.updatedBy != me && item.updatedAt >= from && logs.none { it.at == item.updatedAt }
        val since = logs.filter { it.at?.isBefore(from) != true }.map { it.change }
        val fields = since.filterIsInstance<HistoryChange.Edit>().flatMap { it.fields }.toSet()
        return when {
            unlogged || since.any { it is HistoryChange.Add || it is HistoryChange.Remove } -> OthersSince.EVERYTHING
            else -> OthersSince.Wrote(fields, since.any { it is HistoryChange.SetHave })
        }
    }

    /**
     * The write that takes [step] back or puts it on again, by the phone's copy of its [item] (null: not there) and the
     * list's [itemCount]: per field, only what [others] have not written since and still has the value I left; an add
     * or a removal only when nobody touched the item (H4).
     */
    fun plan(
        step: HistoryStep,
        item: ListItem?,
        itemCount: Int,
        me: String,
        others: OthersSince,
    ): StepPlan {
        val change = step.change
        val added = (change as? HistoryChange.Add)?.item?.createdAt ?: step.last.at // the item's may be an estimate
        val reverse = reverse(change, item, me, others as? OthersSince.Wrote ?: OthersSince.NOTHING, added)
        val batch = reverse?.on(step.last.itemId)?.let { CountedWrites.batch(it, item?.have) }
        return when {
            batch == null -> StepPlan.ChangedSince
            others == OthersSince.NotKnown -> StepPlan.NotKnown
            reverse is HistoryChange.Add && CountedWrites.isFull(itemCount) -> StepPlan.ListFull
            else -> StepPlan.Write(batch, reverse, me.takeIf { (change as? HistoryChange.Remove)?.mine == true })
        }
    }

    /**
     * As [plan], of the move [change] of [item] in [order] (null: the list has none): only while its place there is the
     * one I left, whatever else happened to the item, unless it is gone. An item that had no place gets the one it is
     * shown by without ([HandOrder.ownPlace], with its [createdAt]), as an entry taken out beside another write of the
     * order comes back in the phone's copy; it is taken out only of an add that is not confirmed.
     */
    fun move(
        change: HistoryChange.Move,
        item: ListItem?,
        order: HandOrder?,
        createdAt: Instant?,
    ): StepPlan =
        when {
            item == null -> {
                StepPlan.ChangedSince
            }

            order == null || order.place(item.id) != change.after -> {
                StepPlan.MovedSince
            }

            else -> {
                val to = change.before ?: order.ownPlace(item.id, createdAt)
                val back = to?.let { mapOf(item.id to it) }.orEmpty()
                StepPlan.Move(HandMove(item, back, setOf(item.id) - back.keys, before = change.after))
            }
        }

    /** What is left of [change] on [item] beside what others [wrote], an undone add with [createdAt]; null: nothing. */
    private fun reverse(
        change: HistoryChange,
        item: ListItem?,
        me: String,
        wrote: OthersSince.Wrote,
        createdAt: Instant?,
    ): HistoryChange? {
        val now = item?.fields
        val untouched = wrote == OthersSince.NOTHING
        return when (change) {
            is HistoryChange.Remove -> {
                HistoryChange.Add(change.item).takeIf { item == null && untouched }
            }

            is HistoryChange.Add -> {
                if (!untouched || now != change.item.fields || item.have != change.item.have) return null
                HistoryChange.Remove(change.item.copy(createdAt = createdAt), item.createdBy == me)
            }

            is HistoryChange.Edit -> {
                val fields = (change.fields - wrote.fields).filter { now != null && now[it] == change.after[it] }
                if (now == null || fields.isEmpty()) null else HistoryChange.Edit(now, now.with(fields, change.before))
            }

            is HistoryChange.SetHave -> {
                HistoryChange.SetHave(!change.have).takeIf { item?.have == change.have && !wrote.have }
            }

            is HistoryChange.Move -> {
                null // [move] plans it
            }
        }
    }

    private fun HistoryChange.on(itemId: String): ItemChange? =
        when (this) {
            is HistoryChange.Add -> ItemChange.Create(itemId, item.have)
            is HistoryChange.Remove -> ItemChange.Delete(itemId)
            is HistoryChange.Edit -> ItemChange.Edit(itemId, fields)
            is HistoryChange.SetHave -> ItemChange.SetHave(itemId, have)
            is HistoryChange.Move -> null
        }
}

/** These fields with [fields] as in [from]. */
internal fun ItemFields.with(
    fields: Collection<ItemField?>,
    from: ItemFields,
) = ItemFields(
    if (ItemField.Name in fields) from.name else name,
    if (ItemField.ReleaseYear in fields) from.releaseYear else releaseYear,
    if (ItemField.ReReleaseYear in fields) from.reReleaseYear else reReleaseYear,
)
