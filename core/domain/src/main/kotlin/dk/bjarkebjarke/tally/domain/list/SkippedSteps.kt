package dk.bjarkebjarke.tally.domain.list

/**
 * The changes of mine that one tap on Undo or Redo passed over, as nothing of them was left (M3-28; M3.md H4). Counted
 * by change, so one in conflict, which has two steps (H5), once.
 */
class SkippedSteps {
    /** Nothing was left of [step], whose item was last seen as [name]. */
    fun add(
        step: HistoryStep,
        name: String,
    ): Unit = TODO("$step $name")

    /** What the tap answers when it ends with [end]; of a single change, with nothing taken back, its name. */
    fun answer(end: ItemStep): ItemStep = TODO("$end")
}
