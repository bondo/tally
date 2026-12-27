package dk.bjarkebjarke.tally.openlist

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToIndex
import dk.bjarkebjarke.tally.OpenListScreenNoOps
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.list.ItemFilter
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.Progress
import dk.bjarkebjarke.tally.domain.list.Sharing
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

// trace: M2-327 ITEM-01.1 ITEM-03.1

private fun item(name: String) = ListItem(name, name, false, null, null, "sam", Instant.EPOCH, Instant.EPOCH, "sam")

/** M2-327: the open list at its top stays there when another item becomes the first row. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-w360dp-h640dp")
class OpenListStaysAtTopTest {
    @get:Rule
    val compose = createComposeRule()

    private val rows = List(30) { item("Item $it") }
    private var shown by mutableStateOf(rows)
    private var readOnly = false

    private fun show() =
        compose.setContent {
            TallyTheme(false) {
                OpenListScreenNoOps(
                    OpenListUiState.Loaded(
                        "Christmas",
                        ListKind.PLAIN,
                        Progress(0, shown.size),
                        Sharing.Private,
                        shown,
                        ItemFilter.ALL,
                        empty = false,
                        readOnly = readOnly,
                    ),
                )
            }
        }

    private fun scrollTo(index: Int) = compose.onNodeWithTag(OPEN_LIST_ITEMS_TAG).performScrollToIndex(index)

    @Test
    fun aNewFirstItemIsOnScreenAtTheTop() {
        show()
        shown = listOf(item("Added")) + rows
        compose.onNodeWithText("Added").assertIsDisplayed()
    }

    @Test
    fun aRemovedFirstItemBroughtBackIsOnScreen() {
        show()
        shown = rows.drop(1)
        compose.onNodeWithText("Item 1").assertIsDisplayed()
        shown = rows
        compose.onNodeWithText("Item 0").assertIsDisplayed()
    }

    @Test
    fun scrolledDownThePlaceStays() {
        show()
        scrollTo(15)
        shown = listOf(item("Added")) + rows
        compose.onNodeWithText("Item 15").assertIsDisplayed()
        compose.onNodeWithText("Added").assertDoesNotExist()
    }

    @Test
    fun aReadOnlyListKeepsItsPromptAtTheTop() {
        readOnly = true
        show()
        shown = listOf(item("Added")) + rows
        compose.onNodeWithText("Update", substring = true).assertIsDisplayed()
    }
}
