package dk.bjarkebjarke.tally

import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.tryPerformAccessibilityChecks
import androidx.test.ext.junit.runners.AndroidJUnit4
import dk.bjarkebjarke.tally.domain.session.SecondFactor
import dk.bjarkebjarke.tally.secondfactor.SECOND_FACTOR_CODE_TAG
import dk.bjarkebjarke.tally.secondfactor.SECOND_FACTOR_TITLE_TAG
import dk.bjarkebjarke.tally.secondfactor.SecondFactorRoute
import dk.bjarkebjarke.tally.secondfactor.SecondFactorViewModel
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakeSecondFactorResolver
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * M2-49.5.4 (F12, AUTH-09.3, wireframe 31): the code screen on the device, ATF checks on (P15), over the real view
 * model and a fake resolver. Sign-in hosts it in the app; here it is opened directly.
 */
@RunWith(AndroidJUnit4::class)
class SecondFactorScreenTest {
    @get:Rule
    val compose = createComposeRule()

    @Before
    fun enableChecks() {
        compose.enableAccessibilityChecks()
    }

    @Test
    fun theCodeScreenOpensAndTakesACode() {
        val viewModel = SecondFactorViewModel(SecondFactor(FakeConnectivity(), FakeSecondFactorResolver()))
        compose.setContent { TallyTheme { SecondFactorRoute(viewModel, {}, {}, {}) } }
        compose.onNodeWithTag(SECOND_FACTOR_TITLE_TAG).assertExists()
        reportingAccessibilityFailures { compose.onAllNodes(isRoot()).tryPerformAccessibilityChecks() }
        compose.onNodeWithTag(SECOND_FACTOR_CODE_TAG).performTextInput("4821")
        reportingAccessibilityFailures { compose.onAllNodes(isRoot()).tryPerformAccessibilityChecks() }
    }
}
