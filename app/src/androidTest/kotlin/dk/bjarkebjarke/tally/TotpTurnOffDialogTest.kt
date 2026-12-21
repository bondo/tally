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
import dk.bjarkebjarke.tally.totp.TOTP_SIGN_IN_AGAIN_TAG
import dk.bjarkebjarke.tally.totp.TOTP_TURN_OFF_TAG
import dk.bjarkebjarke.tally.totp.TotpTurnOffDialog
import dk.bjarkebjarke.tally.totp.TotpTurnOffError
import dk.bjarkebjarke.tally.totp.TotpTurnOffUiState
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

// trace: M2-49.5.3 AUTH-09.4

/**
 * M2-49.5.3 (F12, AUTH-09.4, wireframe 29's host): the question before two-step verification goes off, and the same
 * dialog with the sign-in-again answer, each with ATF checks on (P15).
 */
@RunWith(AndroidJUnit4::class)
class TotpTurnOffDialogTest {
    @get:Rule
    val compose = createComposeRule()

    @Before
    fun enableChecks() {
        compose.enableAccessibilityChecks()
    }

    @Test
    fun theQuestionAndTheSignInAgainAnswerOpen() {
        val on = TotpTurnOffUiState(offered = true, on = true)
        var state by mutableStateOf(on)
        compose.setContent { TallyTheme(false) { TotpTurnOffDialog(state, {}, {}, {}) } }
        compose.onNodeWithTag(TOTP_TURN_OFF_TAG).assertExists()
        reportingAccessibilityFailures { compose.onAllNodes(isRoot()).tryPerformAccessibilityChecks() }
        state = on.copy(error = TotpTurnOffError.RecentLoginRequired)
        compose.onNodeWithTag(TOTP_SIGN_IN_AGAIN_TAG).assertExists()
        reportingAccessibilityFailures { compose.onAllNodes(isRoot()).tryPerformAccessibilityChecks() }
    }
}
