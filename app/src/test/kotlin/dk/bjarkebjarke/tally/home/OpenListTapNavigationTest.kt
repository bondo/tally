package dk.bjarkebjarke.tally.home

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dk.bjarkebjarke.tally.TallyAppNoOps
import dk.bjarkebjarke.tally.domain.list.ListRow
import dk.bjarkebjarke.tally.domain.list.Progress
import dk.bjarkebjarke.tally.domain.list.Sharing
import dk.bjarkebjarke.tally.domain.start.StartStep
import dk.bjarkebjarke.tally.start.StartUiState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// trace: M2-88 LIST-01.5

/** M2-88 (bug #945): a tap on a list in the Lists screen opens that list; Back returns to the Lists screen. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en")
class OpenListTapNavigationTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun show() =
        compose.setContent {
            TallyAppNoOps(
                StartUiState.Ready(StartStep.Home),
                lists = ListsUiState.Loaded(listOf(ListRow("l1", "Groceries", Progress(1, 2), Sharing.Private))),
                openList = { id, _, _ ->
                    Text("Open list $id")
                },
            )
        }

    @Test
    fun tappingAListRowOpensThatListAndSystemBackReturns() {
        show()
        compose.onNodeWithText("Groceries").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Open list l1").assertExists()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        compose.onNodeWithText("Open list l1").assertDoesNotExist()
        compose.onNodeWithText("Groceries").assertExists()
    }

    @Test
    fun withoutATapTheOverviewStaysAndNoListIsOpen() {
        show()
        compose.onNodeWithText("Groceries").assertExists()
        compose.onNodeWithText("Open list l1").assertDoesNotExist()
    }
}
