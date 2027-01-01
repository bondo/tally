package dk.bjarkebjarke.tally.home

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToIndex
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.list.ListRow
import dk.bjarkebjarke.tally.domain.list.Progress
import dk.bjarkebjarke.tally.domain.list.Sharing
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// trace: M2-327.1 LIST-06.2

private fun row(
    id: String,
    name: String,
) = ListRow(id, name, Progress(0, 0), Sharing.Private)

/** M2-327.1: the Archived lists screen at its top stays there when another list becomes the first row. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-w360dp-h640dp")
class ArchivedListsStayAtTopTest {
    @get:Rule
    val compose = createComposeRule()

    private val all = List(30) { row("$it", "List $it") }
    private var rows by mutableStateOf(all)

    private fun show() = compose.setContent { TallyTheme(false) { ArchivedListsScreen(rows, {}, {}, {}) } }

    private fun scrollTo(index: Int) = compose.onNode(hasScrollToIndexAction()).performScrollToIndex(index)

    @Test
    fun aNewFirstListIsOnScreenAtTheTop() {
        show()
        rows = listOf(row("new", "Arrived first")) + all
        compose.onNodeWithText("Arrived first").assertIsDisplayed()
    }

    @Test
    fun anotherOrderShowsItsFirstListAtTheTop() {
        show()
        rows = all.reversed()
        compose.onNodeWithText("List 29").assertIsDisplayed()
    }

    @Test
    fun scrolledDownThePlaceStays() {
        show()
        scrollTo(15)
        rows = listOf(row("new", "Arrived first")) + all
        compose.onNodeWithText("List 15").assertIsDisplayed()
        compose.onNodeWithText("Arrived first").assertDoesNotExist()
    }

    @Test
    fun aRestoredPlaceStaysWhenTheRowsArriveLater() {
        val tester = StateRestorationTester(compose)
        var atStart = all
        lateinit var read: MutableState<List<ListRow>>
        tester.setContent {
            read = remember { mutableStateOf(atStart) }
            TallyTheme(false) { ArchivedListsScreen(read.value, {}, {}, {}) }
        }
        scrollTo(15)
        atStart = emptyList()
        tester.emulateSavedInstanceStateRestore()
        read.value = all
        compose.onNodeWithText("List 15").assertIsDisplayed()
    }
}
