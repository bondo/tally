package dk.bjarkebjarke.tally.openlist

import android.view.View
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.list.ListKind
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Bug #958, frame by frame (docs/proposals/animation-testing.md section 2): the real add sheet inside its
 * ModalBottomSheet, test clock stepped one frame at a time. A fake keyboard starts rising on the frame the name field
 * gets focus (as a real one does) and its inset is dispatched to every window root each frame. Once the sheet has
 * started to rise it must keep rising until it rests: a flat stretch while it is still short of its resting top is the
 * "second step". Robolectric shows no real keyboard; the device check stays with the owner.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AddItemSheetRiseTest {
    @get:Rule
    val compose = createComposeRule()

    private fun roots(): List<View> {
        val global = Class.forName("android.view.WindowManagerGlobal").getMethod("getInstance").invoke(null)
        val names = global.javaClass.getMethod("getViewRootNames").invoke(global) as Array<*>
        val root = global.javaClass.getMethod("getRootView", String::class.java)
        return names.map { root.invoke(global, it) as View }
    }

    private fun dispatchIme(px: Int) =
        compose.runOnUiThread {
            val insets =
                WindowInsetsCompat
                    .Builder()
                    .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, px))
                    .setVisible(WindowInsetsCompat.Type.ime(), px > 0)
                    .build()
            roots().forEach { ViewCompat.dispatchApplyWindowInsets(it, insets) }
        }

    private fun nameFocused() =
        compose
            .onNode(hasSetTextAction() and hasText("Name"))
            .fetchSemanticsNode()
            .config[SemanticsProperties.Focused]

    @Test
    @Config(qualifiers = "en")
    fun theSheetKeepsRisingWhileTheKeyboardRises() {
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
        val tops = mutableListOf<Float>()
        var keyboardFrames = 0
        var keyboardStart = -1
        repeat(FRAMES) {
            if (nameFocused()) {
                if (keyboardStart < 0) keyboardStart = it
                keyboardFrames++
            }
            dispatchIme(minOf(keyboardFrames, KEYBOARD_FRAMES) * STEP_PX)
            tops +=
                compose
                    .onNodeWithText("Add item")
                    .getBoundsInRoot()
                    .top.value
            compose.mainClock.advanceTimeByFrame()
        }
        val rest = tops.last()
        val start = tops.indexOfFirst { it < tops.first() }
        // the sheet has begun to rise by the time the keyboard is half way up, not after it has finished
        withClue("sheet first rose on frame $start, keyboard started on $keyboardStart; tops $tops") {
            (start in 0..keyboardStart + KEYBOARD_FRAMES / 2) shouldBe true
        }
        val stalled = (start + 1 until tops.size).filter { tops[it] >= tops[it - 1] && tops[it] > rest + SETTLED_DP }
        // a failure lists the frames on which the sheet stood still short of its resting top
        stalled shouldBe emptyList()
    }

    private companion object {
        const val FRAMES = 80
        const val KEYBOARD_FRAMES = 15
        const val STEP_PX = 20
        const val SETTLED_DP = 2f // a spring's last frames move by less than this
    }
}
