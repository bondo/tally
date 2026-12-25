package dk.bjarkebjarke.tally.domain.list

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * What a tap on Undo or Redo of one [OpenHistory] waits for: each write noted, till it is settled, and each refused one
 * while the server is read to tell what follows (M2-321). Such a write is no step meanwhile but may be one again, sent
 * again, so a tap that did not wait would take back the step before it. Under the lock of its [history], as who waits
 * may be resumed in place and then asks that.
 */
class StepWaits internal constructor(
    private val history: OpenHistory,
) {
    private val unsettled = mutableSetOf<String>()
    private val checks = mutableSetOf<String>()
    private var ended = false
    private val none = MutableStateFlow(true)

    /** Whether there is nothing to wait for. */
    val quiet: StateFlow<Boolean> = none.asStateFlow()

    internal fun noted(id: String) = update { unsettled += id }

    internal fun settled(id: String) = update { unsettled -= id }

    /** The server is read to tell what follows the denial of the write noted as [id], till [checked]. */
    fun checking(id: String) = update { checks += id }

    /** What follows that denial is done: the write was sent again ([OpenHistory.resent]), or will not be. */
    fun checked(id: String) = update { checks -= id }

    /** The history is not used any more: a tap goes on, as a sign-out may leave what it waits for unanswered. */
    internal fun end() = update { ended = true }

    private fun update(change: () -> Unit) =
        synchronized(history) {
            change()
            none.value = ended || (unsettled.isEmpty() && checks.isEmpty())
        }
}
