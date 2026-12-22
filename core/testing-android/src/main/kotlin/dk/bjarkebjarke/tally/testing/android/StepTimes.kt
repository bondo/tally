package dk.bjarkebjarke.tally.testing.android

/** Stub: credits the time to the step being started, as the marks in ListDeleteEmulatorTest do. */
class StepTimes(
    private val slowMs: Long,
    private val nowMs: () -> Long,
) {
    private val done = mutableListOf<Pair<String, Long>>()
    private var since = 0L

    fun start(step: String) {
        val now = nowMs()
        done += step to now - since
        since = now
    }

    fun clear() = done.clear()

    fun slow(): String = done.filter { it.second > slowMs }.joinToString { "${it.first} took ${it.second} ms" }

    override fun toString(): String = done.joinToString { "${it.first} ${it.second} ms" }
}
