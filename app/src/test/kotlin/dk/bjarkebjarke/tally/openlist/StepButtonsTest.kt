package dk.bjarkebjarke.tally.openlist

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import dk.bjarkebjarke.tally.domain.list.StepsOffered
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// trace: M3-05.1 ITEM-06.4 ITEM-07.4

/** M3-05.1: the Undo and Redo buttons, not yet on a screen. */
@RunWith(RobolectricTestRunner::class)
class StepButtonsTest {
    @get:Rule
    val compose = createComposeRule()

    private val taps = mutableListOf<Boolean>()

    private fun show(offered: StepsOffered) = compose.setContent { StepButtons(offered, { taps += it }) }

    @Test
    @Config(qualifiers = "en")
    fun eachIsOffWithNoStepToTake() {
        show(StepsOffered())
        compose.onNodeWithContentDescription("Undo").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Redo").assertIsNotEnabled()
    }

    @Test
    @Config(qualifiers = "en")
    fun undoAloneIsOnWithOnlyAStepToUndo() {
        show(StepsOffered(undo = true))
        compose.onNodeWithContentDescription("Undo").assertIsEnabled()
        compose.onNodeWithContentDescription("Redo").assertIsNotEnabled()
    }

    @Test
    @Config(qualifiers = "en")
    fun redoAloneIsOnWithOnlyAStepToRedo() {
        show(StepsOffered(redo = true))
        compose.onNodeWithContentDescription("Undo").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Redo").assertIsEnabled()
    }

    @Test
    @Config(qualifiers = "en")
    fun eachSaysWhichWayItGoes() {
        show(StepsOffered(undo = true, redo = true))
        compose.onNodeWithContentDescription("Undo").assertIsEnabled().performClick()
        compose.onNodeWithContentDescription("Redo").assertIsEnabled().performClick()
        taps shouldBe listOf(false, true)
    }

    @Test
    @Config(qualifiers = "da")
    fun theyAreNamedInDanish() {
        show(StepsOffered())
        compose.onNodeWithContentDescription("Fortryd").assertExists()
        compose.onNodeWithContentDescription("Gentag").assertExists()
    }
}
