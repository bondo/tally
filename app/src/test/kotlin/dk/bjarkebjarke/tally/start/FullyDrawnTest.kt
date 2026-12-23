package dk.bjarkebjarke.tally.start

import androidx.activity.ComponentActivity
import androidx.activity.FullyDrawnReporter
import androidx.activity.FullyDrawnReporterOwner
import androidx.activity.compose.LocalFullyDrawnReporterOwner
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import dk.bjarkebjarke.tally.HOME_WAIT_MS
import dk.bjarkebjarke.tally.TallyAppNoOps
import dk.bjarkebjarke.tally.account.DeleteAccountUiState
import dk.bjarkebjarke.tally.domain.start.HouseholdNotice
import dk.bjarkebjarke.tally.domain.start.StartStep
import dk.bjarkebjarke.tally.home.HOME_TAG
import dk.bjarkebjarke.tally.home.ListsUiState
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** M2-41 (#713 fix 1): the activity reports fully drawn once the start root is Ready, never while it is Loading. */
@RunWith(RobolectricTestRunner::class)
class FullyDrawnTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var reports = 0
    private var state by mutableStateOf<StartUiState>(StartUiState.Loading)
    private var lists by mutableStateOf<ListsUiState>(ListsUiState.Loading)

    private val owner =
        object : FullyDrawnReporterOwner {
            override val fullyDrawnReporter = FullyDrawnReporter(Runnable::run) { reports++ }
        }

    private fun show() {
        compose.setContent {
            CompositionLocalProvider(
                LocalFullyDrawnReporterOwner provides owner,
            ) { TallyAppNoOps(state, lists = lists) }
        }
    }

    @Test
    fun doesNotReportWhileLoading() {
        show()
        compose.waitForIdle()
        reports shouldBe 0
    }

    @Test
    fun reportsOnceWhenTheStateBecomesReady() {
        show()
        state = StartUiState.Ready(StartStep.SignIn)
        compose.waitForIdle()
        reports shouldBe 1
        state = StartUiState.Ready(StartStep.Home)
        compose.waitForIdle()
        reports shouldBe 1
    }

    @Test
    fun doesNotReportForTheFinishOfADeletion() {
        show()
        state = StartUiState.FinishDeletion(DeleteAccountUiState())
        compose.waitForIdle()
        reports shouldBe 0
    }

    /** M2-29 (#713): on the home the Lists overview's first value (cache or server) is part of fully drawn. */
    @Test
    fun doesNotReportOnTheHomeWhileTheListsAreLoading() {
        show()
        state = StartUiState.Ready(StartStep.Home)
        compose.waitForIdle()
        reports shouldBe 0
    }

    @Test
    fun reportsOnTheHomeOnceTheListsHaveTheirFirstValue() {
        show()
        state = StartUiState.Ready(StartStep.Home)
        compose.waitForIdle()
        lists = ListsUiState.Loaded(emptyList())
        compose.waitForIdle()
        reports shouldBe 1
    }

    @Test
    fun otherStepsDoNotWaitForTheLists() {
        show()
        state = StartUiState.Ready(StartStep.SignIn)
        compose.waitForIdle()
        reports shouldBe 1
    }

    /** R3-01: behind a household notice the home is shown, so it waits for the Lists too. */
    @Test
    fun doesNotReportBehindANoticeWhileTheListsAreLoading() {
        show()
        state = StartUiState.Ready(StartStep.Notice(HouseholdNotice.Removed("Home")))
        compose.waitForIdle()
        reports shouldBe 0
    }

    @Test
    fun reportsBehindANoticeOnceTheListsHaveTheirFirstValue() {
        show()
        state = StartUiState.Ready(StartStep.Notice(HouseholdNotice.Removed("Home")))
        compose.waitForIdle()
        lists = ListsUiState.Loaded(emptyList())
        compose.waitForIdle()
        reports shouldBe 1
    }

    // trace: M2-46
    @Test
    fun theHomeIsFirstDrawnWithTheListsFirstValue() {
        show()
        state = StartUiState.Ready(StartStep.Home)
        compose.onNodeWithTag(HOME_TAG).assertDoesNotExist()
        lists = ListsUiState.Loaded(emptyList())
        compose.onNodeWithTag(HOME_TAG).assertExists()
    }

    // trace: M2-46
    @Test
    fun aNoticeDoesNotWaitForTheLists() {
        show()
        state = StartUiState.Ready(StartStep.Notice(HouseholdNotice.Removed("Home")))
        compose.onNode(isDialog()).assertExists()
        compose.onNodeWithTag(HOME_TAG).assertDoesNotExist()
        lists = ListsUiState.Loaded(emptyList())
        compose.onNodeWithTag(HOME_TAG).assertExists()
    }

    // trace: M2-46
    @Test
    fun theHomeDoesNotWaitForListsThatNeverAnswer() {
        show()
        state = StartUiState.Ready(StartStep.Home)
        compose.mainClock.advanceTimeBy(HOME_WAIT_MS)
        compose.onNodeWithTag(HOME_TAG).assertExists()
        reports shouldBe 0
    }
}
