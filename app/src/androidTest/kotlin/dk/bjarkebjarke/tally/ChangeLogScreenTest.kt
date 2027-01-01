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
import dk.bjarkebjarke.tally.domain.list.LineWhat
import dk.bjarkebjarke.tally.domain.list.LogEnd
import dk.bjarkebjarke.tally.domain.list.LogLine
import dk.bjarkebjarke.tally.domain.list.LogRow
import dk.bjarkebjarke.tally.domain.list.LogText
import dk.bjarkebjarke.tally.domain.list.RunKind
import dk.bjarkebjarke.tally.domain.list.Who
import dk.bjarkebjarke.tally.home.Heard
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.ZoneOffset

// trace: M3-24.5.7

/**
 * M3-24.5.7 (F12, wireframes 59, 66 to 68 and 71): the log of changes and its states on the device, with ATF
 * checks on (P15). The screen is shown by itself: nothing opens it yet (M3-24.5.12).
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
        val line = LogLine("log", "1", null, null, LineWhat.Checked("Butter", have = true))
        val many = LogRow.Run(Who.Me, RunKind.Ticked, listOf("2", "3", "4").map { line.copy(entryId = it) }, false)
        val lines = listOf(LogRow.Day(null), LogRow.Single(Who.Me, line), many)
        val states =
            listOf(
                ChangeLogUiState.Shown(LogText(emptyList(), LogEnd.SinceStart(null)), offline = true),
                ChangeLogUiState.NotOnPhone,
                ChangeLogUiState.Failed(offline = false, retrying = false),
                ChangeLogUiState.Failed(offline = true, retrying = true),
                ChangeLogUiState.Shown(LogText(lines, LogEnd.More(null)), unread = true, told = 1),
                ChangeLogUiState.Shown(LogText(lines, LogEnd.More(null)), offline = true),
            )
        var state by mutableStateOf<ChangeLogUiState>(ChangeLogUiState.Loading)
        compose.setContent {
            TallyTheme(false) {
                val day = LocalDate.of(2026, 12, 10)
                ChangeLogScreen(state, "Groceries", emptyMap(), ZoneOffset.UTC, day, Heard(), {}, {}, {}, {}, {})
            }
        }
        states.forEach {
            state = it
            compose.onNodeWithTag(CHANGE_LOG_TAG).assertExists()
            reportingAccessibilityFailures { compose.onAllNodes(isRoot()).tryPerformAccessibilityChecks() }
        }
    }
}
