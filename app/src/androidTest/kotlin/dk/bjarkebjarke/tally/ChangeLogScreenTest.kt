package dk.bjarkebjarke.tally

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.tryPerformAccessibilityChecks
import androidx.test.ext.junit.runners.AndroidJUnit4
import dk.bjarkebjarke.tally.changelog.CHANGE_LOG_TAG
import dk.bjarkebjarke.tally.changelog.ChangeLogScreen
import dk.bjarkebjarke.tally.changelog.ChangeLogUiState
import dk.bjarkebjarke.tally.domain.list.LogEnd
import dk.bjarkebjarke.tally.domain.list.LogText
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

// trace: M3-24.5.7 LIST-08.9 LIST-08.10 LIST-08.12

/**
 * M3-24.5.7 (F12, wireframes 67, 68 and 71): the states without lines of the log of changes on the device, with ATF
 * checks on (P15). The screen is shown by itself: nothing opens it yet (M3-24.5.8).
 */
@RunWith(AndroidJUnit4::class)
class ChangeLogScreenTest {
    @get:Rule
    val compose = createComposeRule()

    @Before
    fun enableChecks() {
        compose.enableAccessibilityChecks()
    }

    @Test
    fun theLogAndItsStatesPassTheChecks() {
        val states =
            listOf(
                ChangeLogUiState.Shown(LogText(emptyList(), LogEnd.SinceStart(null)), offline = true),
                ChangeLogUiState.NotOnPhone,
                ChangeLogUiState.Failed(offline = false, retrying = false),
                ChangeLogUiState.Failed(offline = true, retrying = true),
            )
        var state by mutableStateOf<ChangeLogUiState>(ChangeLogUiState.Loading)
        compose.setContent { TallyTheme(false) { ChangeLogScreen(state, "Groceries", {}, {}) } }
        states.forEach {
            state = it
            compose.onNodeWithTag(CHANGE_LOG_TAG).assertExists()
            reportingAccessibilityFailures { compose.onAllNodes(isRoot()).tryPerformAccessibilityChecks() }
        }
    }
}
