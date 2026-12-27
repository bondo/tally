package dk.bjarkebjarke.tally.home

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToIndex
import dk.bjarkebjarke.tally.HomeScreenNoOps
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.list.ListRow
import dk.bjarkebjarke.tally.domain.list.ListTypeFilter
import dk.bjarkebjarke.tally.domain.list.Progress
import dk.bjarkebjarke.tally.domain.list.Sharing
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// trace: M2-327 LIST-01.4 LIST-01.6 LIST-07.2

private fun row(
    id: String,
    name: String,
) = ListRow(id, name, Progress(0, 0), Sharing.Private)

/** M2-327: the Lists screen at its top stays there when another list becomes the first row. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-w360dp-h640dp")
class ListsStayAtTopTest {
    @get:Rule
    val compose = createComposeRule()

    private val rows = List(30) { row("$it", "List $it") }
    private var state by mutableStateOf(ListsUiState.Loaded(rows))

    private fun show() = compose.setContent { TallyTheme(false) { HomeScreenNoOps(state = state) } }

    private fun scrollTo(index: Int) = compose.onNode(hasScrollToIndexAction()).performScrollToIndex(index)

    @Test
    fun aNewFirstListIsOnScreenAtTheTop() {
        show()
        state = state.copy(rows = listOf(row("new", "Shared with me")) + rows)
        compose.onNodeWithText("Shared with me").assertIsDisplayed()
    }

    @Test
    fun anotherOrderShowsItsFirstListAtTheTop() {
        show()
        state = state.copy(rows = rows.reversed())
        compose.onNodeWithText("List 29").assertIsDisplayed()
    }

    @Test
    fun aTypeFilterTurnedOffShowsTheNewFirstListAtTheTop() {
        state = state.copy(type = ListTypeFilter.PLAIN)
        show()
        state = state.copy(rows = listOf(row("new", "Collection")) + rows, type = ListTypeFilter.ALL)
        compose.onNodeWithText("Collection").assertIsDisplayed()
    }

    @Test
    fun scrolledDownThePlaceStays() {
        show()
        scrollTo(15)
        state = state.copy(rows = listOf(row("new", "Shared with me")) + rows)
        compose.onNodeWithText("List 15").assertIsDisplayed()
        compose.onNodeWithText("Shared with me").assertDoesNotExist()
    }
}
