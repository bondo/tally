package dk.bjarkebjarke.tally.domain.list

import java.time.Instant

/** Stub: the tests come first. */
class OpenHistory(
    private val me: String,
) {
    fun note(
        itemId: String,
        item: ListItem?,
        change: HistoryChange,
        undoes: String? = null,
        redoes: String? = null,
    ): String = listOfNotNull(me, itemId, item, change, undoes, redoes).joinToString()

    fun settled(id: String) = check(id.isNotEmpty())

    fun seen(read: (Set<String>) -> List<ListItem>) = check(read(emptySet()).isEmpty())

    fun stacks(): HistoryStacks = History.stacks(emptyList())

    fun plan(
        step: HistoryStep,
        item: ListItem?,
        createdAt: Instant?,
        itemCount: Int,
    ): StepPlan =
        StepPlans.plan(step.copy(last = step.last.copy(at = createdAt)), item, itemCount, me, OthersSince.NOTHING)
}
