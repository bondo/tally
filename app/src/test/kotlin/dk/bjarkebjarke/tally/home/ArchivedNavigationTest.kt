package dk.bjarkebjarke.tally.home

import androidx.activity.ComponentActivity
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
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
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// trace: M2-199.3.2 LIST-06.2 LIST-06.4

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
            openList = { id, onBack -> Button(onBack) { Text("open $id") } },
        )

    private fun openArchived() {
        compose.onNodeWithText("Archived (1)").performClick()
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

    @Test
    fun withNoArchivedListLeftTheScreenCloses() {
        compose.setContent { App() }
        openArchived()
        lists = ListsUiState.Loaded(listOf(AWAY))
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
}
