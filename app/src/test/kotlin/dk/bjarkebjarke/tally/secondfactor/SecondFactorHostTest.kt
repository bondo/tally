package dk.bjarkebjarke.tally.secondfactor

import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.StateRestorationTester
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
// trace: M2-163.5.1 AUTH-04.4 AUTH-09.3

/**
 * The code step over a host's screen, for the hosts that share it (AUTH-04.4, AUTH-09.3): M2-49.5.6 (class A), and
 * its back stack as a NavDisplay (M2-163.5.1, class B).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en")
class SecondFactorHostTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val resolver = FakeSecondFactorResolver()
    private val calls = mutableListOf<String>()
    private var needed by mutableStateOf(false)
    private val restoration = StateRestorationTester(compose)
    private var backsPastTheHost = 0
    private var codeStepBack = {}
    private var codeStepDone = {}
    private var codeStepStartAgain = {}

    @Before
    fun mainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetDispatcher() = Dispatchers.resetMain()

    private fun show() {
        val viewModel = SecondFactorViewModel(SecondFactor(FakeConnectivity(), resolver))
        restoration.setContent {
            TallyTheme(false) {
                BackHandler { backsPastTheHost++ }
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
                        codeStepBack = onBack
                        codeStepDone = onDone
                        codeStepStartAgain = onStartAgain
                        SecondFactorRoute(viewModel, onBack, onDone, onStartAgain)
                    },
                ) { HostScreen() }
            }
        }
    }

    /** A host's screen with saved state of its own: a tap counter. */
    @Composable
    private fun HostScreen() {
        var taps by rememberSaveable { mutableIntStateOf(0) }
        Column {
            Text("The host's screen")
            Text("Tapped $taps", Modifier.clickable { taps++ })
        }
    }

    private fun tapThenNeedACode() {
        compose.onNodeWithText("Tapped 0").performClick()
        needACode()
    }

    private fun needACode() {
        needed = true
        compose.waitForIdle()
    }

    private fun systemBack() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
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

    @Test
    fun theHostsScreenKeepsItsStateUnderTheCodeStepUntilBack() {
        show()
        tapThenNeedACode()
        systemBack()
        compose.onNodeWithText("Tapped 1").assertExists()
    }

    @Test
    fun theHostsScreenKeepsItsStateUnderTheCodeStepUntilTheCodeIsAccepted() {
        show()
        tapThenNeedACode()
        verify()
        compose.onNodeWithText("Tapped 1").assertExists()
    }

    @Test
    fun theHostsScreenKeepsItsStateUnderTheCodeStepUntilTheCodeStepExpires() {
        resolver.answer = TotpAnswer.NotSignedIn
        show()
        tapThenNeedACode()
        verify()
        compose.onNodeWithText("Tapped 1").assertExists()
    }

    @Test
    fun theBackStackIsRestoredAndBackStillReturnsOneScreenToTheHostsKeptState() {
        show()
        tapThenNeedACode()
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithTag(SECOND_FACTOR_TITLE_TAG).assertExists()
        systemBack()
        compose.onNodeWithText("Tapped 1").assertExists()
        compose.onNodeWithTag(SECOND_FACTOR_TITLE_TAG).assertDoesNotExist()
        backsPastTheHost shouldBe 0
    }

    @Test
    fun aRestoredStackWithNoCodeStepShowsTheHostsScreenOnly() {
        show()
        needACode()
        systemBack()
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("The host's screen").assertExists()
        compose.onNodeWithTag(SECOND_FACTOR_TITLE_TAG).assertDoesNotExist()
    }

    @Test
    fun aCodeNeededAgainWhileTheCodeStepShowsAddsNoSecondEntry() {
        show()
        needACode()
        needACode()
        systemBack()
        compose.onNodeWithText("The host's screen").assertExists()
    }

    @Test
    fun backOnTheHostsScreenIsNotTheHostsToTake() {
        show()
        systemBack()
        needACode()
        systemBack()
        systemBack()
        backsPastTheHost shouldBe 2
    }

    /** A popped step can stay composed for a frame: an answer it takes then is nobody's. */
    @Test
    fun anAnswerTakenByTheCodeStepAfterItWasLeftCallsNothing() {
        show()
        needACode()
        compose.runOnIdle {
            codeStepBack()
            codeStepDone()
            codeStepStartAgain()
        }
        compose.waitForIdle()
        calls shouldBe listOf("shown")
    }

    /** The route's own BackHandler takes system Back first: a step without one shows the display's own. */
    @Test
    fun systemBackOnACodeStepWithNoHandlerOfItsOwnPopsItFromTheStack() {
        restoration.setContent {
            BackHandler { backsPastTheHost++ }
            SecondFactorHost(needed, { needed = false }, {}, {}, { _, _, _ -> Text("A plain code step") }) {
                Text("The host's screen")
            }
        }
        needACode()
        systemBack()
        compose.onNodeWithText("The host's screen").assertExists()
        backsPastTheHost shouldBe 0
    }
}
