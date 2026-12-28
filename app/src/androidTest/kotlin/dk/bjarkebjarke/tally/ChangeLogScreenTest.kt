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
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.ZoneId

// trace: M3-24.5.7 LIST-08.9 LIST-08.10 LIST-08.12

/**
 * M3-24.5.7 (F12, wireframes 58 to 71): the log of changes on the device in each of its states, with ATF checks on
 * (P15). The screen is shown by itself: nothing opens it yet (M3-24.5.8).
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
        val ticks = listOf("Milk", "Bread", "Eggs").map { LogLine("a", it, null, null, LineWhat.Checked(it, true)) }
        val rows = listOf(LogRow.Day(null), LogRow.Run(Who.Me, RunKind.Ticked, ticks, complete = true))
        val lines = ChangeLogUiState.Shown(LogText(rows, LogEnd.More(null)))
        val states =
            listOf(
                lines,
                lines.copy(offline = true),
                lines.copy(unread = true),
                ChangeLogUiState.Shown(LogText(emptyList(), LogEnd.SinceStart(null))),
                ChangeLogUiState.NotOnPhone,
                ChangeLogUiState.Failed(offline = false, retrying = false),
            )
        var state by mutableStateOf<ChangeLogUiState>(ChangeLogUiState.Loading)
        val zone = ZoneId.of("Europe/Copenhagen")
        compose.setContent {
            TallyTheme(false) {
                ChangeLogScreen(state, "Groceries", emptyMap(), zone, LocalDate.of(2026, 12, 10), {}, {}, {}, {})
            }
        }
        states.forEach {
            state = it
            compose.onNodeWithTag(CHANGE_LOG_TAG).assertExists()
            reportingAccessibilityFailures { compose.onAllNodes(isRoot()).tryPerformAccessibilityChecks() }
        }
    }
}
