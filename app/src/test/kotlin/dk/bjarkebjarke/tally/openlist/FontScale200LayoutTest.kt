package dk.bjarkebjarke.tally.openlist

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Density
import dk.bjarkebjarke.tally.OpenListScreenNoOps
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.connectivity.BannerState
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.Progress
import dk.bjarkebjarke.tally.domain.list.Sharing
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// trace: M2-75

/** M2-75 (R2-02, R2-03): what the English dark 200 % goldens found, asserted as layout, not as pixels. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-w360dp-h640dp-xhdpi")
class FontScale200LayoutTest {
    @get:Rule
    val compose = createComposeRule()

    private fun at200(content: @androidx.compose.runtime.Composable () -> Unit) =
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) {
                TallyTheme(true, content)
            }
        }

    private fun lines(text: String): Int {
        val node = compose.onNodeWithText(text).fetchSemanticsNode()
        return node.boundsInRoot.height.toInt()
    }

    @Test
    fun theEditSheetActionsKeepTheirLabelsOnOneLineAt200Percent() {
        val fields = ItemFieldsState(ListKind.COLLECTION, ItemSheetText("Star", "1985", "2015"), null, false, 2076)
        // the sheet is a window of its own, which ignores a LocalDensity override: the system font scale applies
        RuntimeEnvironment.setFontScale(2f)
        compose.setContent {
            TallyTheme(true) {
                EditItemSheet(
                    EditItemSheetState(fields, false),
                    EditItemSheetActions({}, {}, {}, {}, {}, {}, {}),
                )
            }
        }
        // Save is as tall as Cancel's single line: not broken into "Sa" / "ve"
        (lines("Save") <= lines("Cancel") + 1) shouldBe true
    }

    @Test
    fun theOfflineEmptyListScrollsClearOfTheAddItemButtonAt200Percent() {
        val state =
            OpenListUiState.Loaded(
                "Board games",
                ListKind.COLLECTION,
                Progress(0, 0),
                Sharing.Private,
                emptyList(),
                false,
                true,
            )
        at200 { OpenListScreenNoOps(state, banner = BannerState.Offline) }
        compose.onNode(hasScrollAction()).performTouchInput { repeat(3) { swipeUp() } }
        // at the end of the scroll the last line clears the Add item button
        val body = compose.onNodeWithText("Add the first item", substring = true).fetchSemanticsNode().boundsInRoot
        val fab = compose.onNodeWithText("Add item").fetchSemanticsNode().boundsInRoot
        (body.bottom <= fab.top) shouldBe true
    }
}
