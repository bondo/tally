package dk.bjarkebjarke.tally.domain.list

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
     * [logs] the others' entries of the list from the step on, null when the server has not answered: then the phone's
     * own notes, [noted], decide. Nobody wrote since when the item's last write is still the step's, or the step is not
     * confirmed yet. When someone else wrote the item last and no entry has that time (an older app version), they
     * count as having written all of it.
     */
    fun othersSince(
        step: HistoryStep,
        item: ListItem?,
        me: String,
        logs: Collection<HistoryEntry>?,
        noted: OthersSince = OthersSince.NotKnown,
    ): OthersSince = TODO("M3-02.1 $step $item $me $logs $noted")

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
    ): StepPlan = TODO("M3-02.1 $step $item $itemCount $me $others")
}
