package dk.bjarkebjarke.tally.domain.list

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * What a tap on Undo or Redo of one [OpenHistory] waits for: each write noted, till it is settled, and the refused ones
 * while the server is read to tell what follows (M2-321), if its step depends on that ([StepTap.known]). Under the lock
 * of its [history], as who waits may be resumed in place and then asks that.
 */
class StepWaits internal constructor(
    private val history: OpenHistory,
) {
    private val unsettled = mutableSetOf<String>()
    private var closed = false
    private val settled = MutableStateFlow(true)
    private val checked = MutableStateFlow<Set<String>>(emptySet())

    /** Whether every write noted is settled. */
    val quiet: StateFlow<Boolean> = settled.asStateFlow()

    /** The refused writes being checked: each is no step meanwhile, but is one again if it is sent again. */
    val checks: StateFlow<Set<String>> = checked.asStateFlow()

    internal fun noted(id: String) = update { unsettled += id }

    internal fun settled(id: String) = update { unsettled -= id }

    /** The server is read to tell what follows the denial of the write noted as [id], till [checked]. */
    fun checking(id: String) = update { checked.value += id }

    /** What follows that denial is done: the write was sent again ([OpenHistory.resent]), or will not be. */
    fun checked(id: String) = update { checked.value -= id }

    /** The history is not used any more: a tap goes on, as a sign-out may leave what it waits for unanswered. */
    internal fun end() = update { closed = true }

    private fun update(change: () -> Unit) =
        synchronized(history) {
            change()
            if (closed) checked.value = emptySet()
            settled.value = closed || unsettled.isEmpty()
        }
}

/**
 * One tap on Undo or Redo ([redo]) of [history], from when it was made: what it is of is told by the steps there were
 * then, a refused change being checked counted as one ([StepWaits.checks]), and not by what is left after a wait.
 */
class StepTap(
    private val history: OpenHistory,
    val redo: Boolean,
) {
    private val newest =
        synchronized(history) {
            history.entries
                .lastOrNull()
                ?.id
                .orEmpty()
        }
    private val aim = whole()

    /** Whether the next step is the same whatever follows the denials being checked, so there is no need to wait. */
    val known: Boolean get() = synchronized(history) { whole() == history.stacks().next(redo) }

    /** The name of the item whose change the tap was of, when that was refused and is not sent again: it takes none. */
    val lost: String?
        get() =
            synchronized(history) {
                aim?.last?.takeIf { it.id in history.denied && it.id !in history.waits.checks.value }
            }?.let { history.name(it.itemId) }

    /** The step to take, once [known]. Null when there is none, also when that is a change I made after the tap. */
    val next: HistoryStep?
        get() =
            history.stacks().next(redo)?.takeUnless {
                it.last.id > newest && it.last.undoes == null && it.last.redoes == null
            }

    private fun whole() =
        synchronized(history) { history.stacks(history.denied - history.waits.checks.value).next(redo) }
}
