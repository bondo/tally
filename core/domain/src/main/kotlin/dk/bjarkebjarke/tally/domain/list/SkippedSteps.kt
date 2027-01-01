package dk.bjarkebjarke.tally.domain.list

/**
 * The changes of mine that one tap on Undo or Redo passed over, as nothing of them was left (M3-28; M3.md H4). Counted
 * by change, so one in conflict, which has two steps (H5), once.
 */
class SkippedSteps {
    /** What the tap says of each change when it is the only one. */
    private val alone = mutableMapOf<String, ItemStep>()

    val count: Int get() = alone.size

    /** Nothing was left of [step], whose item was last seen as [name]; [moved]: a move, and it has another place. */
    fun add(
        step: HistoryStep,
        name: String,
        moved: Boolean = false,
    ) {
        alone[step.id] = if (moved) ItemStep.MovedSince(name) else ItemStep.ChangedSince(name)
    }

    /**
     * What the tap answers when it ends with [end]; of a single change, with nothing taken back, its name. An [end]
     * that is itself a change with nothing left, as one that was refused, is one more: the tap did not go past it.
     */
    fun answer(end: ItemStep): ItemStep {
        if (alone.isEmpty()) return end
        val single = alone.values.singleOrNull()
        return when (end) {
            is ItemStep.Done, is ItemStep.Skipped, ItemStep.ListFull -> ItemStep.Skipped(count, end)
            is ItemStep.ChangedSince, is ItemStep.MovedSince -> ItemStep.Skipped(count + 1, ItemStep.Nothing)
            ItemStep.ReadOnly, ItemStep.Nothing, ItemStep.Failed -> single ?: ItemStep.Skipped(count, end)
        }
    }
}
