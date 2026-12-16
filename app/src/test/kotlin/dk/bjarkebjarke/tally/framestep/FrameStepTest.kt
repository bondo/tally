package dk.bjarkebjarke.tally.framestep

import androidx.activity.ComponentActivity
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

// trace: M2-94.1

/**
 * M2-94.1 (docs/proposals/animation-testing.md section 2): self-tests of the frame-stepped helper. The positive cases
 * run a known tween on the Compose test clock; the negative cases show that each assertion fails, with a readable
 * message, on the motion it exists to catch.
 */
@RunWith(RobolectricTestRunner::class)
class FrameStepTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var target by mutableFloatStateOf(0f)
    private var shown = 0f

    private fun showTween(durationMs: Int) {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            val value by animateFloatAsState(target, tween(durationMs, easing = LinearEasing), label = "self-test")
            shown = value
        }
        compose.mainClock.advanceTimeByFrame()
        target = 1f
        Snapshot.sendApplyNotifications()
    }

    @Test
    fun aKnownTweenSettlesInTheExpectedNumberOfFrames() {
        showTween(durationMs = FRAME_MS * TWEEN_FRAMES)
        val samples = compose.mainClock.stepFrames(max = SETTLED_FRAME + 1, read = { shown }, until = { it == 1f })
        samples.settledAfter shouldBe samples.values.lastIndex
        samples.settledAfter shouldBe (SETTLED_FRAME)
        samples.assertMonotone(increasing = true)
        samples.assertSettlesWithin(SETTLED_FRAME)
    }

    @Test
    fun aTweenThatIsLongerThanTheLimitFailsWithTheFrameCount() {
        showTween(durationMs = FRAME_MS * 40)
        val failure =
            shouldThrow<AssertionError> {
                compose.mainClock.stepFrames(max = 5, read = { shown }, until = {
                    it ==
                        1f
                })
            }
        failure.message!! shouldContain "after 5 frames"
        failure.message!! shouldContain "last value"
    }

    @Test
    fun theSamplesStartWithTheFrameBeforeTheFirstStep() {
        var counter = 0
        val samples = compose.mainClock.stepFrames(max = 3, read = { counter++ }, until = { it == 2 })
        samples.values shouldBe listOf(0, 1, 2)
    }

    @Test
    fun aValueThatNeverChangesPassesNeverChanges() {
        FrameSamples(listOf("a", "a", "a")).assertNeverChanges()
    }

    @Test
    fun aValueThatJumpsFailsNeverChangesWithTheFrameAndBothValues() {
        val failure = shouldThrow<AssertionError> { FrameSamples(listOf("a", "a", "b", "b")).assertNeverChanges() }
        failure.message!! shouldContain "frame 2"
        failure.message!! shouldContain "a"
        failure.message!! shouldContain "b"
    }

    @Test
    fun oneChangePassesChangesAtMostOnceAndTwoFail() {
        FrameSamples(listOf(1, 1, 2, 2)).assertChangesAtMostOnce()
        val failure = shouldThrow<AssertionError> { FrameSamples(listOf(1, 2, 2, 3)).assertChangesAtMostOnce() }
        failure.message!! shouldContain "changed 2 times"
        failure.message!! shouldContain "frame 1"
        failure.message!! shouldContain "frame 3"
    }

    @Test
    fun aListReorderedMidTransitionFailsNeverChanges() {
        val frames = listOf(listOf("a", "b"), listOf("a", "b"), listOf("b", "a"), listOf("b", "a"))
        val failure = shouldThrow<AssertionError> { FrameSamples(frames).assertNeverChanges() }
        failure.message!! shouldContain "frame 2"
        failure.message!! shouldContain "[a, b]"
        failure.message!! shouldContain "[b, a]"
    }

    @Test
    fun aValueThatGoesBackFailsMonotoneAndNondecreasingValuesPass() {
        FrameSamples(listOf(0f, 0.5f, 0.5f, 1f)).assertMonotone(increasing = true)
        FrameSamples(listOf(1f, 0.5f, 0f)).assertMonotone(increasing = false)
        val failure =
            shouldThrow<AssertionError> { FrameSamples(listOf(0f, 0.6f, 0.4f, 1f)).assertMonotone(increasing = true) }
        failure.message!! shouldContain "frame 2"
        failure.message!! shouldContain "0.6"
        failure.message!! shouldContain "0.4"
        val decreasing =
            shouldThrow<AssertionError> { FrameSamples(listOf(1f, 0.4f, 0.6f, 0f)).assertMonotone(increasing = false) }
        decreasing.message!! shouldContain "decreasing"
        decreasing.message!! shouldContain "frame 2"
    }

    @Test
    fun aValueThatSettlesLateFailsSettlesWithin() {
        val samples = FrameSamples(listOf(0, 1, 2, 3, 3, 3))
        samples.assertSettlesWithin(3)
        val failure = shouldThrow<AssertionError> { samples.assertSettlesWithin(2) }
        failure.message!! shouldContain "settled after 3 frames"
        failure.message!! shouldContain "within 2"
    }

    @Test
    fun aValueThatNeverSettlesFailsStepFramesWithTheFrameCount() {
        var counter = 0
        val failure =
            shouldThrow<AssertionError> {
                compose.mainClock.stepFrames(
                    max = 7,
                    read = { counter++ },
                    until = { false },
                )
            }
        failure.message!! shouldContain "after 7 frames"
        failure.message!! shouldContain "last value 7"
    }

    private companion object {
        const val FRAME_MS = 16
        const val TWEEN_FRAMES = 10

        /** One frame starts the animation and one lands the end value: a tween of N frames settles on frame N + 2. */
        const val SETTLED_FRAME = TWEEN_FRAMES + 2
    }
}
