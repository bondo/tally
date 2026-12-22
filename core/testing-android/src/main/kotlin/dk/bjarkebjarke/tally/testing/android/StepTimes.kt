package dk.bjarkebjarke.tally.testing.android

/**
 * M2-158 (#1279): the steps of an emulator test and what each took, for its failure message. [start] names the step
 * that begins now, and the time until the next [start] is that step's. The issue was first read as a list reaching its
 * listener late, because the 15.5 s stood beside the mark after the wait for the server, not beside the wait.
 */
class StepTimes(
    private val slowMs: Long,
    private val nowMs: () -> Long,
) {
    private val done = mutableListOf<Pair<String, Long>>()
    private var running: String? = null
    private var since = 0L

    fun start(step: String) {
        val now = nowMs()
        running?.let { done += it to now - since }
        running = step
        since = now
    }

    fun clear() {
        done.clear()
        running = null
    }

    /** The finished steps that took longer than the limit, or "". */
    fun slow(): String = done.filter { it.second > slowMs }.joinToString { "${it.first} took ${it.second} ms" }

    /** Every step with its time, the one still running last: where a hang is. */
    override fun toString(): String {
        val last = running?.let { "$it running for ${nowMs() - since} ms" }
        return (done.map { "${it.first} ${it.second} ms" } + listOfNotNull(last)).joinToString()
    }
}
