package dk.bjarkebjarke.tally.testing.android

/** Time for [pollUntil]: the real one on the device, a fake one in the JVM test. */
interface PollClock {
    fun now(): Long

    /** Waits one poll interval. */
    fun pause()
}
