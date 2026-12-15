package dk.bjarkebjarke.tally.home

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import dk.bjarkebjarke.tally.TallyApp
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

// trace: M2-92 LIST-01.1

/**
 * M2-92 (bug #956), R2-01: only a re-order waits for a transition. The Lists screen's first rows, arriving while the
 * screen animates in (after sign-in, say), show at once; they are not held behind the Loading state.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en")
class ListsLoadingDuringTransitionTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var start by mutableStateOf<StartUiState>(StartUiState.Ready(StartStep.SignIn))
    private var lists by mutableStateOf<ListsUiState>(ListsUiState.Loading)

    @Test
    fun rowsThatArriveWhileTheHomeAnimatesInShowAtOnce() {
        compose.setContent { TallyApp(start, lists = lists) }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        start = StartUiState.Ready(StartStep.Home)
        repeat(3) { compose.mainClock.advanceTimeByFrame() } // the Home is composed, its transition still runs
        lists = ListsUiState.Loaded(listOf(ListRow("a", "Alpha", Progress(1, 2), Sharing.Private)))
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithText("Alpha").assertExists()
    }
}
