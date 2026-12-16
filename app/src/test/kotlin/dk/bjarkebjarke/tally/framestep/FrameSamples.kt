package dk.bjarkebjarke.tally.framestep

import androidx.compose.ui.test.MainTestClock

/**
 * M2-94.1: the value read on every frame of a frame-stepped Compose test (`mainClock.autoAdvance = false`).
 * [values] holds frame 0, the frame before the first step, then one value per stepped frame. Each assertion fails with
 * an [AssertionError] that names the frame and the values, so a failing run says what moved and when.
 */
class FrameSamples<T>(
    val values: List<T>,
) {
    /** The frame on which the value last changed, so it held its final value from then on (0 if it never changed). */
    val settledAfter: Int get() = changes().lastOrNull()?.frame ?: 0

    fun assertNeverChanges() {
        val first = changes().firstOrNull() ?: return
        throw AssertionError("expected no change, but it changed at frame ${first.frame}: ${first.from} -> ${first.to}")
    }

    fun assertChangesAtMostOnce() {
        val changes = changes()
        if (changes.size <= 1) return
        val list = changes.joinToString { "frame ${it.frame}: ${it.from} -> ${it.to}" }
        throw AssertionError("expected at most one change, but it changed ${changes.size} times ($list)")
    }

    fun assertSettlesWithin(frames: Int) {
        if (settledAfter > frames) {
            throw AssertionError("expected to settle within $frames frames, but it settled after $settledAfter frames")
        }
    }

    private fun changes(): List<Change<T>> =
        values
            .zipWithNext()
            .withIndex()
            .filter { (_, pair) -> pair.first != pair.second }
            .map { (index, pair) -> Change(index + 1, pair.first, pair.second) }

    private class Change<T>(
        val frame: Int,
        val from: T,
        val to: T,
    )
}

/** Passes when each frame's value is not below (or, with [increasing] false, not above) the frame before. */
fun <C : Comparable<C>> FrameSamples<C>.assertMonotone(increasing: Boolean) {
    values.zipWithNext().withIndex().forEach { (index, pair) ->
        val (from, to) = pair
        val wrong = if (increasing) to < from else to > from
        if (wrong) {
            val direction = if (increasing) "increasing" else "decreasing"
            throw AssertionError("expected $direction values, but at frame ${index + 1} it went $from -> $to")
        }
    }
}

/**
 * Reads [read] on frame 0, then advances one frame at a time and reads again, until [until] holds for a value. Fails
 * with the frame count if [max] frames pass first. The result ends with the frame on which [until] first held.
 */
fun <T> MainTestClock.stepFrames(
    max: Int,
    read: () -> T,
    until: (T) -> Boolean,
): FrameSamples<T> {
    val values = mutableListOf(read())
    while (!until(values.last())) {
        if (values.size > max) {
            throw AssertionError("the condition was not met after $max frames; last value ${values.last()}")
        }
        advanceTimeByFrame()
        values += read()
    }
    return FrameSamples(values)
}
