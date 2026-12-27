package dk.bjarkebjarke.tally.home

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dk.bjarkebjarke.tally.TallyAppNoOps
import dk.bjarkebjarke.tally.domain.list.ListRow
import dk.bjarkebjarke.tally.domain.list.Progress
import dk.bjarkebjarke.tally.domain.list.Sharing
import dk.bjarkebjarke.tally.domain.start.HouseholdNotice
import dk.bjarkebjarke.tally.domain.start.StartStep
import dk.bjarkebjarke.tally.start.StartUiState
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// trace: M3-24.6
// trace: M2-199.3.2 LIST-06.2

/** M3-24.6: the Lists screen says when it shows, and when something else covers it. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en")
class ListsScreenShownTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var shown = 0

    private var state by mutableStateOf<StartUiState>(StartUiState.Ready(StartStep.Home))

    private fun show(lists: ListsUiState) =
        compose.setContent {
            TallyAppNoOps(
                state,
                lists = lists,
                onListsShowing = { shown += if (it) 1 else -1 },
                openList = { id, _, _ -> Text("Open list $id") },
                household = { Text("Household screen") },
            )
        }

    private val rows = ListsUiState.Loaded(listOf(ListRow("l1", "Groceries", Progress(1, 2), Sharing.Private)))

    private fun back() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    @Test
    fun anOpenListCoversTheListsScreenAndBackShowsItAgain() {
        show(rows)
        compose.waitForIdle()
        shown shouldBe 1
        compose.onNodeWithText("Groceries").performClick()
        compose.waitForIdle()
        shown shouldBe 0
        back()
        shown shouldBe 1
    }

    @Test
    fun theHouseholdScreenCoversItToo() {
        show(rows)
        compose.onNodeWithContentDescription("Household").performClick()
        compose.waitForIdle()
        shown shouldBe 0
        back()
        shown shouldBe 1
    }

    @Test
    fun theArchivedScreenCountsAsAListsScreenShowing() {
        show(rows.copy(archived = rows.rows))
        compose.onNodeWithText("Archived (1)").performClick()
        compose.waitForIdle()
        shown shouldBe 1
        compose.onNodeWithText("Groceries").performClick()
        compose.waitForIdle()
        shown shouldBe 0
        back()
        shown shouldBe 1
    }

    @Test
    fun theHomeBehindAHouseholdNoticeShowsToo() {
        state = StartUiState.Ready(StartStep.Notice(HouseholdNotice.Removed("Home")))
        show(rows)
        compose.waitForIdle()
        shown shouldBe 1
        state = StartUiState.Ready(StartStep.Home)
        compose.waitForIdle()
        shown shouldBe 1
    }

    @Test
    fun itSaysItShowsAlsoBeforeTheFirstReadSoTheReadCanStart() {
        show(ListsUiState.Loading)
        compose.waitForIdle()
        shown shouldBe 1
    }
}
