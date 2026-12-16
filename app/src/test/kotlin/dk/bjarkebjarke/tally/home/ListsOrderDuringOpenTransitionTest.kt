package dk.bjarkebjarke.tally.home

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dk.bjarkebjarke.tally.TallyAppNoOps
import dk.bjarkebjarke.tally.domain.list.ListRow
import dk.bjarkebjarke.tally.domain.list.Progress
import dk.bjarkebjarke.tally.domain.list.Sharing
import dk.bjarkebjarke.tally.domain.start.StartStep
import dk.bjarkebjarke.tally.start.StartUiState
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// trace: M2-92 LIST-01.1

private fun row(
    id: String,
    name: String,
) = ListRow(id, name, Progress(1, 2), Sharing.Private)

/**
 * M2-92 (bug #956): opening a list stamps its last-opened time, which moves it to the top of the Lists screen
 * (OQ-35); that screen, still drawn behind the opening list, keeps its order until the open transition has finished.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en")
class ListsOrderDuringOpenTransitionTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var lists by mutableStateOf(ListsUiState.Loaded(listOf(row("a", "Alpha"), row("b", "Bravo"))))

    private fun show() =
        compose.setContent {
            TallyAppNoOps(
                StartUiState.Ready(StartStep.Home),
                lists = lists,
                openList = { id, _ -> Text("Open list $id") },
            )
        }

    private fun top(name: String) = compose.onNodeWithText(name).getBoundsInRoot().top

    @Test
    fun theListsKeepTheirOrderWhileTheOpenTransitionRunsAndAreReorderedWhenBackOnThem() {
        show()
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithText("Bravo").performClick()
        compose.mainClock.advanceTimeByFrame()
        lists = ListsUiState.Loaded(listOf(row("b", "Bravo"), row("a", "Alpha"))) // Bravo was stamped as opened
        compose.mainClock.advanceTimeByFrame()
        (top("Alpha") < top("Bravo")) shouldBe true // still the order it was in when the list was tapped
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        (top("Bravo") < top("Alpha")) shouldBe true // Back shows the order after the stamp
    }

    @Test
    fun aChangeWithNoTransitionShowsAtOnce() {
        show()
        compose.waitForIdle()
        lists = ListsUiState.Loaded(listOf(row("b", "Bravo"), row("a", "Alpha")))
        compose.waitForIdle()
        (top("Bravo") < top("Alpha")) shouldBe true
    }
}
