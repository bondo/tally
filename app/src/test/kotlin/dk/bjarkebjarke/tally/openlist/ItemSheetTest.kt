package dk.bjarkebjarke.tally.openlist

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import androidx.test.espresso.Espresso
import dk.bjarkebjarke.tally.TallyTheme
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Bug #958: the shared item sheet (ItemSheet) dismisses by Back, the scrim, a drag down and the dismiss action. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ItemSheetTest {
    @get:Rule
    val compose = createComposeRule()

    private var dismissed = 0

    private fun show() =
        compose.setContent {
            TallyTheme(false) {
                ItemSheet("Title", { dismissed++ }) {
                    Box(Modifier.fillMaxWidth().height(120.dp).padding(8.dp)) { Text("Body") }
                }
            }
        }

    @Test
    fun theSheetKeepsClearOfTheKeyboard() {
        show()
        compose.mainClock.advanceTimeBy(SLIDE_SETTLED_MILLIS)
        val window = compose.onNodeWithTag(ItemSheetTags.SCRIM).getBoundsInRoot().bottom
        compose.dispatchImeInset(KEYBOARD_PX)
        compose.waitForIdle()
        val keyboardTop = window - (KEYBOARD_PX / compose.density.density).dp
        val bottom = compose.onNodeWithText("Body").getBoundsInRoot().bottom
        withClue("the content ends at $bottom, the keyboard starts at $keyboardTop") {
            (bottom <= keyboardTop) shouldBe true
        }
    }

    @Test
    @Config(qualifiers = "en")
    fun theScrimIsLabelledInEnglish() {
        show()
        compose.onNodeWithTag(ItemSheetTags.SCRIM).assert(hasContentDescription("Close sheet"))
    }

    @Test
    @Config(qualifiers = "da")
    fun theScrimIsLabelledInDanish() {
        show()
        compose.onNodeWithTag(ItemSheetTags.SCRIM).assert(hasContentDescription("Luk arket"))
    }

    @Test
    fun theScrimIsReadAfterTheSheet() {
        show()
        compose
            .onNodeWithTag(ItemSheetTags.SCRIM)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.TraversalIndex, 1f))
    }

    @Test
    fun theContentShowsInTheSheet() {
        show()
        compose.onNodeWithText("Body").assertExists()
    }

    @Test
    fun backDismissesOnce() {
        show()
        Espresso.pressBackUnconditionally()
        compose.waitForIdle()
        dismissed shouldBe 1
    }

    @Test
    fun aTapOnTheScrimDismissesOnce() {
        show()
        compose.onNodeWithTag(ItemSheetTags.SCRIM).performClick()
        compose.waitForIdle()
        dismissed shouldBe 1
    }

    @Test
    fun aTapOnTheContentDoesNotDismiss() {
        show()
        compose.onNodeWithText("Body").performClick()
        compose.waitForIdle()
        dismissed shouldBe 0
    }

    @Test
    fun aLongDragDownOnTheHandleDismisses() {
        show()
        compose.onNodeWithTag(ItemSheetTags.HANDLE).performTouchInput {
            swipe(center, center + Offset(0f, 1_000f), 200)
        }
        compose.waitForIdle()
        dismissed shouldBe 1
    }

    @Test
    fun aShortFastFlickDownDismisses() {
        show()
        compose.onNodeWithTag(ItemSheetTags.HANDLE).performTouchInput {
            swipe(center, center + Offset(0f, FLICK_PX), FLICK_MILLIS) // far under a third of the sheet, but fast
        }
        compose.waitForIdle()
        dismissed shouldBe 1
    }

    @Test
    fun aShortSlowDragDownDoesNotDismissAndTheSheetStays() {
        show()
        compose.onNodeWithTag(ItemSheetTags.HANDLE).performTouchInput {
            swipe(center, center + Offset(0f, 10f), 1_000)
        }
        compose.waitForIdle()
        dismissed shouldBe 0
        compose.onNodeWithText("Body").assertExists()
    }

    @Test
    fun aDragUpDoesNotDismiss() {
        show()
        compose.onNodeWithTag(ItemSheetTags.HANDLE).performTouchInput {
            swipe(center, center - Offset(0f, 300f), 200)
        }
        compose.waitForIdle()
        dismissed shouldBe 0
    }

    @Test
    fun theHandleOffersADismissAction() {
        show()
        compose.onNodeWithTag(ItemSheetTags.HANDLE).performSemanticsAction(SemanticsActions.Dismiss)
        compose.waitForIdle()
        dismissed shouldBe 1
    }

    private companion object {
        const val KEYBOARD_PX = 300
        const val FLICK_PX = 40f // about 1,300 px/s with FLICK_MILLIS: over the threshold, under a third of the sheet
        const val FLICK_MILLIS = 30L
        const val SLIDE_SETTLED_MILLIS = 1_000L
    }
}
