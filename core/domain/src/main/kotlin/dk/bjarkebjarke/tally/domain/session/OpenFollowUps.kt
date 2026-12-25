package dk.bjarkebjarke.tally.domain.session

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first

/**
 * M2-323: the steps after a write that are not done yet: its answer, the check of a refused one, the answer of what is
 * sent again. A sign-out waits for them ([LocalUserData.awaitRefusedChanges]). A step begins the one that follows it
 * before it ends itself, so a change is open here from the moment it is queued till it is saved or given up, also while
 * it is held for another one, whose own step is open then. Thread-safe.
 */
class OpenFollowUps {
    private val steps = HashSet<Long>()
    private var last = 0L
    private val open = MutableStateFlow(false)

    /** A step begins; [end] takes the number it answers. */
    @Synchronized
    fun begin(): Long {
        steps += ++last
        open.value = true
        return last
    }

    /** [step] is done; nothing when it ended before or was forgotten by [clear]. */
    @Synchronized
    fun end(step: Long) {
        steps -= step
        open.value = steps.isNotEmpty()
    }

    /** Forgets every step: a sign-out dropped the writes, and their answers may never come. */
    @Synchronized
    fun clear() {
        steps.clear()
        open.value = false
    }

    /** Suspends until no step is open. */
    suspend fun awaitNone() {
        open.first { !it }
    }
}
