package dk.bjarkebjarke.tally

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.tryPerformAccessibilityChecks
import androidx.test.ext.junit.runners.AndroidJUnit4
import dk.bjarkebjarke.tally.domain.account.AccountProfile
import dk.bjarkebjarke.tally.domain.session.TotpSecret
import dk.bjarkebjarke.tally.domain.session.TotpSetup
import dk.bjarkebjarke.tally.testing.FakeTotpMultiFactor
import dk.bjarkebjarke.tally.totp.TOTP_CODE_TAG
import dk.bjarkebjarke.tally.totp.TOTP_SETUP_TITLE_TAG
import dk.bjarkebjarke.tally.totp.TOTP_WARNING_TAG
import dk.bjarkebjarke.tally.totp.TotpEnrolRoute
import dk.bjarkebjarke.tally.totp.TotpEnrolViewModel
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * M2-49.5.2 (F12, AUTH-09.1, AUTH-09.2, wireframes 29, 30): the enrol screen on the device, ATF checks on (P15), over
 * the real view model and a fake factor. Account does not host it yet (the entry is a follow-up), so it is opened
 * directly; the warning and then the setup step with the QR code are each checked.
 */
@RunWith(AndroidJUnit4::class)
class TotpEnrolScreenTest {
    @get:Rule
    val compose = createComposeRule()

    @Before
    fun enableChecks() {
        compose.enableAccessibilityChecks()
    }

    @Test
    fun theWarningThenTheSetupStepWithTheQrCodeOpen() {
        val setup = TotpSetup(TotpSecret.parse("JBSWY3DPEHPK3PXP")!!, "ann@example.com")
        val viewModel =
            TotpEnrolViewModel(FakeTotpMultiFactor(setup)) { AccountProfile("Ann", "ann@example.com", true) }
        compose.setContent { TallyTheme { TotpEnrolRoute(viewModel, {}, {}, {}) } }
        compose.onNodeWithTag(TOTP_WARNING_TAG).assertExists()
        reportingAccessibilityFailures { compose.onAllNodes(isRoot()).tryPerformAccessibilityChecks() }
        compose.onNodeWithText(context(R.string.totp_continue)).performClick()
        compose.waitUntil { compose.onAllNodes(hasTestTag(TOTP_SETUP_TITLE_TAG)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag(TOTP_CODE_TAG).performTextInput("4821")
        reportingAccessibilityFailures { compose.onAllNodes(isRoot()).tryPerformAccessibilityChecks() }
    }

    private fun context(id: Int) =
        androidx.test.platform.app.InstrumentationRegistry
            .getInstrumentation()
            .targetContext
            .getString(id)
}
