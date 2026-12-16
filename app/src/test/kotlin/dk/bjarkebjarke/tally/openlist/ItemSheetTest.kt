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
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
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
}
