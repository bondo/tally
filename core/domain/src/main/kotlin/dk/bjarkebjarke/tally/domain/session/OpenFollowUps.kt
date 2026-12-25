package dk.bjarkebjarke.tally.domain.session

import kotlinx.coroutines.yield

/** M2-323: compile stub, which waits for nothing. */
class OpenFollowUps {
    private var last = 0L

    fun begin(): Long = ++last

    fun end(step: Long) {
        last = maxOf(last, step)
    }

    fun clear() {
        last = 0
    }

    suspend fun awaitNone() = yield()
}
