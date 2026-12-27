package dk.bjarkebjarke.tally.domain.list

/**
 * The changes of mine that one tap on Undo or Redo passed over, as nothing of them was left (M3-28; M3.md H4). Counted
 * by change, so one in conflict, which has two steps (H5), once.
 */
class SkippedSteps {
    private val names = mutableMapOf<String, String>()

    val count: Int get() = names.size

    /** Nothing was left of [step], whose item was last seen as [name]. */
    fun add(
        step: HistoryStep,
        name: String,
    ) {
        names[step.id] = name
    }

    /** What the tap answers when it ends with [end]; of a single change, with nothing taken back, its name. */
    fun answer(end: ItemStep): ItemStep {
        if (names.isEmpty()) return end
        return when (end) {
            is ItemStep.Done, is ItemStep.Skipped, ItemStep.ListFull -> {
                ItemStep.Skipped(count, end)
            }

            // refused: one more, which the tap does not go past
            is ItemStep.ChangedSince -> {
                ItemStep.Skipped(count + 1, ItemStep.Nothing)
            }

            ItemStep.ReadOnly, ItemStep.Nothing, ItemStep.Failed -> {
                names.values.singleOrNull()?.let(ItemStep::ChangedSince) ?: ItemStep.Skipped(count, end)
            }
        }
    }
}
