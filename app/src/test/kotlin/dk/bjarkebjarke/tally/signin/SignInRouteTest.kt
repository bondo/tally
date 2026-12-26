package dk.bjarkebjarke.tally.signin

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.session.GoogleSignIn
import dk.bjarkebjarke.tally.testing.FakeAuthentication
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakeGoogleCredentials
import dk.bjarkebjarke.tally.testing.FakeSessionState
import dk.bjarkebjarke.tally.testing.NothingToClear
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
import org.robolectric.annotation.Config

// trace: M1-86 AUTH-01.3
// trace: M2-218.1.2 SYNC-03.1

/** M1-86 (R1-01): the route wires the Google button to the view model and the switch to the screen. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en")
class SignInRouteTest {
    @get:Rule
    val compose = createComposeRule()

    private val authentication = FakeAuthentication()
    private var email = 0

    @Before
    fun mainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetDispatcher() = Dispatchers.resetMain()

    private fun show(googleEnabled: Boolean) =
        compose.setContent {
            val viewModel =
                SignInViewModel(
                    GoogleSignIn(FakeConnectivity(), FakeGoogleCredentials(), authentication, NothingToClear),
                    FakeSessionState(),
                )
            TallyTheme(false) { SignInRoute(viewModel, onEmail = { email++ }, googleEnabled = googleEnabled) }
        }

    @Test
    fun theGoogleButtonSignsInWithThePickedTokenWhenTheSwitchIsOn() {
        show(googleEnabled = true)
        compose.onNodeWithText("Continue with Google").performClick()
        authentication.googleIdTokens shouldBe listOf("fake-google-id-token")
        email shouldBe 0
    }

    /** M2-218.1.2 (ADR 0005): the line is gone when the screen is opened afresh, and kept over a recreation. */
    @Test
    fun theNoConnectionLineSurvivesARecreationButNotANewOpening() {
        val connectivity = FakeConnectivity().apply { online = false }
        val viewModel =
            SignInViewModel(
                GoogleSignIn(connectivity, FakeGoogleCredentials(), authentication, NothingToClear),
                FakeSessionState(),
            )
        var onScreen by mutableStateOf(true)
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            TallyTheme(false) {
                if (onScreen) SignInRoute(viewModel, onEmail = {}, googleEnabled = true)
            }
        }
        compose.onNodeWithText("Continue with Google").performClick()
        compose.onNodeWithText("This needs a connection").assertExists()
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("This needs a connection").assertExists()
        onScreen = false
        compose.waitForIdle()
        onScreen = true
        compose.onNodeWithText("This needs a connection").assertDoesNotExist()
    }

    @Test
    fun noGoogleButtonWhenTheSwitchIsOff() {
        show(googleEnabled = false)
        compose.onNodeWithText("Continue with Google").assertDoesNotExist()
        compose.onNodeWithText("Use email and password").performClick()
        email shouldBe 1
        authentication.googleIdTokens shouldBe emptyList()
    }
}
