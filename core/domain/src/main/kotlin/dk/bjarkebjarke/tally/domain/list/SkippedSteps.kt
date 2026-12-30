package dk.bjarkebjarke.tally.domain.list

/**
 * The changes of mine that one tap on Undo or Redo passed over, as nothing of them was left (M3-28; M3.md H4). Counted
 * by change, so one in conflict, which has two steps (H5), once.
 */
class SkippedSteps {
    private val names = mutableMapOf<String, String>()

    val count: Int get() = names.size

    /** Nothing was left of [step], whose item was last seen as [name]; [moved]: a move, and it has another place. */
    fun add(
        step: HistoryStep,
        name: String,
        moved: Boolean = false,
    ) {
        names[step.id] = if (moved) "" else name // not told apart yet
    }

    /**
     * What the tap answers when it ends with [end]; of a single change, with nothing taken back, its name. One that
     * was refused, [ItemStep.ChangedSince], is one more: the tap did not go past it.
     */
    fun answer(end: ItemStep): ItemStep {
        if (names.isEmpty()) return end
        val single = names.values.singleOrNull()?.let(ItemStep::ChangedSince)
        return when (end) {
            is ItemStep.Done, is ItemStep.Skipped, ItemStep.ListFull -> ItemStep.Skipped(count, end)
            is ItemStep.ChangedSince, is ItemStep.MovedSince -> ItemStep.Skipped(count + 1, ItemStep.Nothing)
            ItemStep.ReadOnly, ItemStep.Nothing, ItemStep.Failed -> single ?: ItemStep.Skipped(count, end)
        }
    }
}
