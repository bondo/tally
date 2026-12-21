package dk.bjarkebjarke.tally.secondfactor

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.session.SecondFactor
import dk.bjarkebjarke.tally.domain.session.TotpAnswer
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakeSecondFactorResolver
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

// trace: M2-49.5.6 AUTH-04.4 AUTH-09.3

/** M2-49.5.6 (AUTH-04.4, AUTH-09.3, class A): the code step over a host's screen, for the three hosts that share it. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en")
class SecondFactorHostTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val resolver = FakeSecondFactorResolver()
    private val calls = mutableListOf<String>()
    private var needed by mutableStateOf(false)

    @Before
    fun mainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetDispatcher() = Dispatchers.resetMain()

    private fun show() {
        val viewModel = SecondFactorViewModel(SecondFactor(FakeConnectivity(), resolver))
        compose.setContent {
            TallyTheme(false) {
                SecondFactorHost(
                    needed,
                    onShow = {
                        calls += "shown"
                        needed = false
                    },
                    onDone = { calls += "done" },
                    onExpire = { calls += "expired" },
                    codeStepScreen = {
                        onBack,
                        onDone,
                        onStartAgain,
                        ->
                        SecondFactorRoute(viewModel, onBack, onDone, onStartAgain)
                    },
                ) { Text("The host's screen") }
            }
        }
    }

    private fun verify() {
        compose.onNodeWithTag(SECOND_FACTOR_CODE_TAG).performTextInput("482193")
        compose.onNodeWithTag(SECOND_FACTOR_VERIFY_TAG).performClick()
        compose.waitForIdle()
    }

    @Test
    fun withNoCodeNeededTheHostsScreenShows() {
        show()
        compose.onNodeWithText("The host's screen").assertExists()
        compose.onNodeWithTag(SECOND_FACTOR_TITLE_TAG).assertDoesNotExist()
        calls shouldBe emptyList()
    }

    @Test
    fun aCodeNeededShowsTheCodeScreenOverTheHostsScreenAndSpendsTheFlagOnce() {
        show()
        needed = true
        compose.waitForIdle()
        compose.onNodeWithTag(SECOND_FACTOR_TITLE_TAG).assertExists()
        compose.onNodeWithText("The host's screen").assertDoesNotExist()
        calls shouldBe listOf("shown")
    }

    @Test
    fun backReturnsToTheHostsScreenAndCallsNothing() {
        show()
        needed = true
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("The host's screen").assertExists()
        compose.onNodeWithTag(SECOND_FACTOR_TITLE_TAG).assertDoesNotExist()
        calls shouldBe listOf("shown")
    }

    @Test
    fun anAcceptedCodeCallsDoneOnceAndReturnsToTheHostsScreen() {
        show()
        needed = true
        compose.waitForIdle()
        verify()
        resolver.codes shouldBe listOf("482193")
        calls shouldBe listOf("shown", "done")
        compose.onNodeWithText("The host's screen").assertExists()
    }

    @Test
    fun whenNothingWaitsForACodeTheHostIsToldOnceAndItsScreenReturns() {
        resolver.answer = TotpAnswer.NotSignedIn
        show()
        needed = true
        compose.waitForIdle()
        verify()
        calls shouldBe listOf("shown", "expired")
        compose.onNodeWithText("The host's screen").assertExists()
    }

    @Test
    fun aWrongCodeStaysOnTheCodeScreenAndTheHostIsNotToldDone() {
        resolver.answer = TotpAnswer.WrongCode
        show()
        needed = true
        compose.waitForIdle()
        verify()
        compose.onNodeWithText("That code is not right").assertExists()
        calls shouldBe listOf("shown")
    }
}
