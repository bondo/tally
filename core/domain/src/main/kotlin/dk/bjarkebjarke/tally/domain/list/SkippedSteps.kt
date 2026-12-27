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
        val refused = end is ItemStep.ChangedSince // one more, which the tap does not go past
        val all = if (refused) count + 1 else count
        return when {
            names.isEmpty() -> end
            end is ItemStep.Done || end == ItemStep.ListFull -> ItemStep.Skipped(all, end)
            all == 1 -> ItemStep.ChangedSince(names.values.single())
            else -> ItemStep.Skipped(all, if (refused) ItemStep.Nothing else end)
        }
    }
}
