package dk.bjarkebjarke.tally.totp

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.Lifecycle
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.account.AccountProfile
import dk.bjarkebjarke.tally.domain.session.TotpSecret
import dk.bjarkebjarke.tally.domain.session.TotpSetup
import dk.bjarkebjarke.tally.testing.FakeSessionState
import dk.bjarkebjarke.tally.testing.FakeTotpMultiFactor
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

// trace: M2-49.5.2 AUTH-09.2
// trace: M2-168 AUTH-09.8

/** M2-49.5.2 (AUTH-09.2, R1-02): a configuration change keeps the setup step and its key; leaving the screen clears. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class TotpEnrolRecreationTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val factor = FakeTotpMultiFactor(TotpSetup(TotpSecret.parse("JBSWY3DPEHPK3PXP")!!, "ann@example.com"))
    private val viewModel =
        TotpEnrolViewModel(factor, TotpKeyNote(), FakeSessionState()) { AccountProfile("Ann", "ann@example.com", true) }
    private var shown by mutableStateOf(true)

    @Before
    fun mainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetDispatcher() = Dispatchers.resetMain()

    private fun showRoute() =
        compose.setContent { TallyTheme(false) { if (shown) TotpEnrolRoute(viewModel, {}, {}, {}, {}) } }

    private fun toSetup() {
        showRoute()
        compose.onNodeWithText("Continue").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("JBSW Y3DP EHPK 3PXP").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun aConfigurationChangeKeepsTheSetupStepAndTheKey() {
        toSetup()
        compose.activityRule.scenario.recreate()
        showRoute()
        compose.waitForIdle()
        compose.onNodeWithText("JBSW Y3DP EHPK 3PXP").performScrollTo().assertIsDisplayed()
        factor.steps shouldBe listOf("startEnrollment")
    }

    /** M2-168: the trip to the authenticator app stops the activity; the key is still there on return. */
    @Test
    fun aTripToAnotherAppKeepsTheKey() {
        toSetup()
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitForIdle()
        compose.onNodeWithText("JBSW Y3DP EHPK 3PXP").performScrollTo().assertIsDisplayed()
        factor.steps shouldBe listOf("startEnrollment")
    }

    @Test
    fun leavingTheScreenForgetsTheKey() {
        toSetup()
        shown = false
        compose.waitForIdle()
        viewModel.uiState.value shouldBe TotpEnrolUiState()
    }
}
