package dk.bjarkebjarke.tally.openlist

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.framestep.assertMonotone
import dk.bjarkebjarke.tally.framestep.stepFrames
import io.kotest.assertions.withClue
import io.kotest.matchers.comparables.shouldBeGreaterThan
import io.kotest.matchers.floats.plusOrMinus
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// trace: M2-94.4

/**
 * M2-94.4 (docs/proposals/animation-testing.md sections 2 and 3, bug #958) on the M2-94.1 frame-step helper. M2-93.1's
 * fix holds no timing decision (a plain `imePadding()` and a plain slide), so there is no state machine to test; what
 * is left to pin is the order of two things on the Compose clock: the name field takes focus a frame after the sheet's
 * window attaches (the keyboard starts then), while the sheet is still sliding in, and the sheet's top follows a
 * stepped fake keyboard inset (dispatched by hand to every window root, see [dispatchImeInset]) on every frame,
 * in a window tall enough for the sheet to move by the whole inset.
 * Robolectric delivers those insets to Compose, so the position is asserted here; the real keyboard and vsync are
 * M2-94.5's.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en")
class AddItemSheetFramesTest {
    @get:Rule
    val compose = createComposeRule()

    private fun open() {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            TallyTheme(false) {
                AddItemSheet(
                    AddItemSheetState(
                        ItemFieldsState(ListKind.COLLECTION, ItemSheetText("", "", ""), null, false, 2076),
                        false,
                    ),
                    AddItemSheetActions({}, {}, {}, {}, {}, {}),
                )
            }
        }
    }

    private fun nameFocused(): Boolean =
        runCatching {
            compose
                .onNode(hasSetTextAction() and hasText("Name"))
                .fetchSemanticsNode()
                .config[SemanticsProperties.Focused]
        }.getOrDefault(false)

    private fun sheetTop(): Float =
        runCatching {
            compose
                .onNodeWithText("Add item")
                .getBoundsInRoot()
                .top.value
        }.getOrDefault(Float.MAX_VALUE)

    @Test
    fun focusIsRequestedOnceAfterTheFirstFrameWhileTheSheetStillSlides() {
        open()
        val tops = mutableListOf<Float>()
        var frame = 0
        val focus =
            compose.mainClock.stepFrames(MAX_FRAMES, {
                tops += sheetTop()
                frame++
                nameFocused()
            }) { frame > SLIDE_FRAMES_MAX }
        val focusedAt = focus.values.indexOf(true)
        val restAt = tops.indexOfFirst { it == tops.last() }
        withClue("focus on frame $focusedAt, the sheet at rest on frame $restAt; tops $tops") {
            // not on the opening frame: the window attaches its content first
            focusedAt shouldBeGreaterThan 0
            focus.assertChangesAtMostOnce()
            // and while the sheet is still sliding, so the keyboard and the slide overlap
            (focusedAt < restAt) shouldBe true
        }
    }

    @Test
    @Config(qualifiers = "en-w360dp-h800dp")
    fun theSheetFollowsASteppedKeyboardUpOnEveryFrame() {
        open()
        compose.mainClock.advanceTimeBy(SLIDE_SETTLED_MILLIS)
        val rest = sheetTop()
        withClue("the sheet is not shown (its title was not found)") { (rest < Float.MAX_VALUE) shouldBe true }
        val density = compose.density.density
        var frame = 0
        val tops =
            compose.mainClock.stepFrames(
                MAX_FRAMES,
                {
                    compose.dispatchImeInset(minOf(frame++, KEYBOARD_FRAMES) * STEP_PX)
                    sheetTop()
                },
            ) { frame > KEYBOARD_FRAMES + SETTLE_FRAMES }
        tops.assertMonotone(increasing = false)
        // on every keyboard frame the sheet is already at least as high as the inset of the frame before (one frame of
        // lag at most), so a sheet that waits for the keyboard and jumps at the end, or jumps ahead of it, fails here
        tops.values.forEachIndexed { i, top ->
            val keyboard = minOf(i, KEYBOARD_FRAMES)
            val expected = rest - (maxOf(keyboard - 1, 0) * STEP_PX) / density
            val ahead = rest - keyboard * STEP_PX / density
            withClue("frame $i: top $top, expected within $ahead and $expected (rest $rest); tops ${tops.values}") {
                (top <= expected + TOLERANCE_DP) shouldBe true
                // and not ahead of the keyboard either
                (top >= ahead - TOLERANCE_DP) shouldBe true
            }
        }
        // and it ends the full keyboard height up
        tops.values.last() shouldBe (rest - KEYBOARD_FRAMES * STEP_PX / density plusOrMinus TOLERANCE_DP)
    }

    private companion object {
        const val MAX_FRAMES = 80
        const val SLIDE_FRAMES_MAX = 30
        const val SLIDE_SETTLED_MILLIS = 600L
        const val KEYBOARD_FRAMES = 15
        const val SETTLE_FRAMES = 3
        const val STEP_PX = 20
        const val TOLERANCE_DP = 0.5f // layout rounds to whole pixels
    }
}
