package dk.bjarkebjarke.tally.home

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dk.bjarkebjarke.tally.TallyAppNoOps
import dk.bjarkebjarke.tally.domain.connectivity.BannerState
import dk.bjarkebjarke.tally.domain.list.ListRow
import dk.bjarkebjarke.tally.domain.list.Progress
import dk.bjarkebjarke.tally.domain.list.Sharing
import dk.bjarkebjarke.tally.domain.start.StartStep
import dk.bjarkebjarke.tally.openlist.HomeNotice
import dk.bjarkebjarke.tally.openlist.OpenListNotice
import dk.bjarkebjarke.tally.start.StartUiState
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// trace: M2-199.3.2 LIST-06.2 LIST-06.4 SYNC-01.4 SYNC-02.4
// trace: M2-199.3.3.1 LIST-06.1

private val AWAY = ListRow("b", "Summer trip", Progress(1, 2), Sharing.Private)

/** M2-199.3.2: the Archived screen on the back stack above the home, under the open list. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en")
class ArchivedNavigationTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var lists by mutableStateOf<ListsUiState>(ListsUiState.Loaded(emptyList(), archived = listOf(AWAY)))

    private var notice by mutableStateOf<HomeNotice?>(null)

    @Composable
    private fun App() =
        TallyAppNoOps(
            StartUiState.Ready(StartStep.Home),
            lists = lists,
            homeNotice = notice,
            openList = { id, onBack, onShowLists ->
                Column {
                    Button(onBack) { Text("open $id") }
                    Button(onShowLists) { Text("archive $id") }
                }
            },
        )

    private fun openArchived() {
        compose.onNodeWithText("Archived (", substring = true).performClick()
        compose.waitForIdle()
    }

    private fun systemBack() {
        compose.waitForIdle()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun assertOnLists() = compose.onNodeWithText("Create list").assertExists()

    @Test
    fun theRowOpensTheScreenAndItsArrowAndSystemBackReturn() {
        compose.setContent { App() }
        openArchived()
        compose.onNodeWithText("Summer trip").assertExists()
        compose.onNodeWithText("Create list").assertDoesNotExist()
        compose.onNodeWithContentDescription("Back").performClick()
        assertOnLists()
        openArchived()
        systemBack()
        assertOnLists()
    }

    /** SYNC-01, SYNC-02: what the Lists screen tells, the Archived screen tells too. */
    @Test
    fun itShowsTheBannerAndTheHomeNotice() {
        compose.setContent { App() }
        lists = ListsUiState.Loaded(emptyList(), banner = BannerState.Offline, archived = listOf(AWAY))
        openArchived()
        compose.onNodeWithText("Offline: changes are sent when you are online again").assertIsDisplayed()
        notice = HomeNotice(OpenListNotice.ListGone) {}
        compose.waitForIdle()
        compose.onNodeWithText("This list is no longer available").assertIsDisplayed()
    }

    @Test
    fun aListOpenedThereGoesBackThere() {
        compose.setContent { App() }
        openArchived()
        compose.onNodeWithText("Summer trip").performClick()
        compose.onNodeWithText("open b").assertExists()
        systemBack()
        compose.onNodeWithText("Summer trip").assertExists()
        compose.onNodeWithText("Create list").assertDoesNotExist()
    }

    /** M2-92, bug #956: opening a list stamps it, which moves it up; the screen behind keeps its order meanwhile. */
    @Test
    fun theRowsKeepTheirOrderWhileAListOpensAndAreReorderedOnTheWayBack() {
        val other = ListRow("c", "Old vinyl", Progress(1, 2), Sharing.Private)

        fun top(name: String) = compose.onNodeWithText(name).getBoundsInRoot().top
        lists = ListsUiState.Loaded(emptyList(), archived = listOf(AWAY, other))
        compose.setContent { App() }
        openArchived()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithText("Old vinyl").performClick()
        compose.mainClock.advanceTimeByFrame()
        lists = ListsUiState.Loaded(emptyList(), archived = listOf(other, AWAY))
        compose.mainClock.advanceTimeByFrame()
        (top("Summer trip") < top("Old vinyl")) shouldBe true
        compose.mainClock.autoAdvance = true
        systemBack()
        (top("Old vinyl") < top("Summer trip")) shouldBe true
    }

    @Test
    fun aNoticeShownThereToItsEndIsOver() {
        var overs = 0
        compose.setContent { App() }
        openArchived()
        notice = HomeNotice(OpenListNotice.ListGone) { overs++ }
        compose.waitForIdle()
        overs shouldBe 0
        compose.mainClock.advanceTimeBy(10_000)
        compose.onNodeWithText("This list is no longer available").assertDoesNotExist()
        overs shouldBe 1
    }

    @Test
    fun withNoArchivedListLeftTheScreenCloses() {
        compose.setContent { App() }
        openArchived()
        lists = ListsUiState.Loaded(listOf(AWAY))
        compose.waitForIdle()
        assertOnLists()
    }

    /** LIST-06.4: "for whatever reason"; the Lists screen then says that the read failed and offers to try again. */
    @Test
    fun aFailedReadClosesTheScreenToo() {
        compose.setContent { App() }
        openArchived()
        lists = ListsUiState.Loaded(emptyList(), failed = true)
        compose.waitForIdle()
        assertOnLists()
    }

    @Test
    fun whenTheLastOneLeavesUnderAnOpenListBackGoesToTheLists() {
        compose.setContent { App() }
        openArchived()
        compose.onNodeWithText("Summer trip").performClick()
        compose.waitForIdle()
        lists = ListsUiState.Loaded(listOf(AWAY))
        compose.waitForIdle()
        compose.onNodeWithText("open b").assertExists()
        systemBack()
        assertOnLists()
    }

    @Test
    fun theScreenStaysOverARecreatedActivityAlsoWhileTheListsLoad() {
        val restoration = StateRestorationTester(compose)
        restoration.setContent { App() }
        openArchived()
        lists = ListsUiState.Loading
        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        compose.onNodeWithText("Create list").assertDoesNotExist()
        lists = ListsUiState.Loaded(emptyList(), archived = listOf(AWAY))
        compose.waitForIdle()
        compose.onNodeWithText("Summer trip").assertExists()
    }

    /** LIST-06.1: a list archived from under the Archived screen (brought back, then archived again) goes to Lists. */
    @Test
    fun archivingAListOpenedFromTheArchivedScreenGoesToLists() {
        compose.setContent { App() }
        openArchived()
        compose.onNodeWithText("Summer trip").performClick()
        compose.onNodeWithText("archive b").performClick()
        compose.waitForIdle()
        assertOnLists()
    }

    /** A message that waits is only text: it closes nothing. */
    @Test
    fun theMessageOfAnArchivedListClosesNoScreen() {
        compose.setContent { App() }
        openArchived()
        notice = HomeNotice(OpenListNotice.ListArchived("l1", "Board games")) {}
        compose.waitForIdle()
        compose.onNodeWithText("Summer trip").assertExists()
        compose.onNodeWithText("Create list").assertDoesNotExist()
    }
}
