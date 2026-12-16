package dk.bjarkebjarke.tally.framestep

import androidx.compose.ui.test.MainTestClock

/** The value read on every frame; [values] starts with the frame before the first step. */
class FrameSamples<T>(
    val values: List<T>,
) {
    val settledAfter: Int get() = notWritten("settledAfter")

    fun assertNeverChanges(): Unit = notWritten("assertNeverChanges")

    fun assertChangesAtMostOnce(): Unit = notWritten("assertChangesAtMostOnce")

    fun assertSettlesWithin(frames: Int): Unit = notWritten("assertSettlesWithin $frames")
}

fun <C : Comparable<C>> FrameSamples<C>.assertMonotone(increasing: Boolean): Unit =
    notWritten("assertMonotone $increasing")

fun <T> MainTestClock.stepFrames(
    max: Int,
    read: () -> T,
    until: (T) -> Boolean,
): FrameSamples<T> = notWritten("stepFrames $max ${read()} ${until(read())}")

private fun notWritten(what: String): Nothing = error("M2-94.1 stub: $what")
