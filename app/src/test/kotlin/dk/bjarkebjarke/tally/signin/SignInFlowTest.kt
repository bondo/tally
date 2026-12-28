package dk.bjarkebjarke.tally.signin

import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.session.GoogleSignIn
import dk.bjarkebjarke.tally.testing.FakeAuthentication
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakeGoogleCredentials
import dk.bjarkebjarke.tally.testing.FakeSessionState
import dk.bjarkebjarke.tally.testing.NothingToClear
import dk.bjarkebjarke.tally.testing.sessionEnds
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// trace: M1-134 AUTH-01.4

/**
 * M1-134 (AUTH-01, AUTH-07): "Use email and password" opens the email screen slot, and its Back returns to sign-in.
 * The email screen itself (M1-139) is a stand-in here.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en")
class SignInFlowTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var checkYourEmail by mutableStateOf(false)
    private var secondFactorNeeded by mutableStateOf(false)
    private var shown = 0
    private val ended = mutableListOf<Boolean>()
    private var staleCreate: () -> Unit = {}
    private var createBack: () -> Unit = {}
    private var flagInMemory: (Boolean) -> Unit = {}
    private val restoration = StateRestorationTester(compose)

    private fun show() {
        val connectivity = FakeConnectivity()
        val signIn =
            SignInViewModel(
                GoogleSignIn(connectivity, FakeGoogleCredentials(), FakeAuthentication(), NothingToClear),
                FakeSessionState(),
                sessionEnds(),
            )
        restoration.setContent {
            // Set by a test as the app sets it from memory: true through a save, gone after a restore.
            var rememberedFlag by remember { mutableStateOf(false) }
            flagInMemory = { rememberedFlag = it }
            TallyTheme(false) {
                SignInFlow(
                    signIn = { onEmail -> SignInRoute(signIn, onEmail) },
                    emailSignIn = { onBack, onCreate, onForgot ->
                        staleCreate = onCreate
                        var taps by rememberSaveable { mutableIntStateOf(0) }
                        Column {
                            Text("Taps $taps", Modifier.clickable { taps++ })
                            Text("Email screen", Modifier.clickable(onClick = onBack))
                            Text("Create link", Modifier.clickable(onClick = onCreate))
                            Text("Forgot link", Modifier.clickable(onClick = onForgot))
                        }
                    },
                    createAccount = { onBack ->
                        createBack = onBack
                        Text("Create screen", Modifier.clickable(onClick = onBack))
                    },
                    resetPassword = { onBack -> Text("Reset screen", Modifier.clickable(onClick = onBack)) },
                    checkYourEmail = checkYourEmail || rememberedFlag,
                    verifyEmail = { Text("Check screen") },
                    secondFactorNeeded = secondFactorNeeded,
                    spendSecondFactor = {
                        shown++
                        secondFactorNeeded = false
                    },
                    secondFactorEnded = { ended += it },
                    secondFactor = { onBack, onStartAgain ->
                        // As SecondFactorRoute: the code screen has a back handler of its own.
                        BackHandler { onBack() }
                        Column {
                            Text("Code screen", Modifier.clickable(onClick = onBack))
                            Text("Code expired", Modifier.clickable(onClick = onStartAgain))
                        }
                    },
                )
            }
        }
    }

    @Test
    fun startsOnTheSignInScreen() {
        show()
        compose.onNodeWithText("Use email and password").assertExists()
        compose.onNodeWithText("Email screen").assertDoesNotExist()
    }

    @Test
    fun theEmailButtonOpensTheEmailScreenAndItsBackReturns() {
        show()
        compose.onNodeWithText("Use email and password").performClick()
        compose.onNodeWithText("Email screen").assertExists()
        compose.onNodeWithText("Use email and password").assertDoesNotExist()
        compose.onNodeWithText("Email screen").performClick()
        compose.onNodeWithText("Use email and password").assertExists()
    }

    private fun systemBack() = compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }

    @Test
    fun systemBackFromTheEmailScreenReturnsToSignIn() {
        show()
        compose.onNodeWithText("Use email and password").performClick()
        compose.onNodeWithText("Email screen").assertExists()
        systemBack()
        compose.onNodeWithText("Use email and password").assertExists()
        compose.onNodeWithText("Email screen").assertDoesNotExist()
    }

    @Test
    fun theFlowHandlesBackOnlyOnTheEmailScreen() {
        show()
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.hasEnabledCallbacks() shouldBe false }
        compose.onNodeWithText("Use email and password").performClick()
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.hasEnabledCallbacks() shouldBe true }
        systemBack()
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.hasEnabledCallbacks() shouldBe false }
    }

    @Test
    fun theCreateLinkOpensTheCreateScreenAndItsBackReturnsToTheEmailScreen() {
        show()
        compose.onNodeWithText("Use email and password").performClick()
        compose.onNodeWithText("Create link").performClick()
        compose.onNodeWithText("Create screen").assertExists()
        compose.onNodeWithText("Email screen").assertDoesNotExist()
        compose.onNodeWithText("Create screen").performClick()
        compose.onNodeWithText("Email screen").assertExists()
    }

    @Test
    fun systemBackFromTheCreateScreenReturnsToTheEmailScreenThenSignIn() {
        show()
        compose.onNodeWithText("Use email and password").performClick()
        compose.onNodeWithText("Create link").performClick()
        systemBack()
        compose.onNodeWithText("Email screen").assertExists()
        systemBack()
        compose.onNodeWithText("Use email and password").assertExists()
    }

    @Test
    fun theForgotLinkOpensTheResetScreenAndItsBackReturnsToTheEmailScreen() {
        show()
        compose.onNodeWithText("Use email and password").performClick()
        compose.onNodeWithText("Forgot link").performClick()
        compose.onNodeWithText("Reset screen").assertExists()
        compose.onNodeWithText("Email screen").assertDoesNotExist()
        compose.onNodeWithText("Reset screen").performClick()
        compose.onNodeWithText("Email screen").assertExists()
        compose.onNodeWithText("Reset screen").assertDoesNotExist()
    }

    @Test
    fun systemBackFromTheResetScreenReturnsToTheEmailScreenThenSignIn() {
        show()
        compose.onNodeWithText("Use email and password").performClick()
        compose.onNodeWithText("Forgot link").performClick()
        systemBack()
        compose.onNodeWithText("Email screen").assertExists()
        systemBack()
        compose.onNodeWithText("Use email and password").assertExists()
    }

    @Test
    fun theCheckYourEmailScreenReplacesWhateverIsShownWhileItsFlagIsSet() {
        show()
        compose.onNodeWithText("Use email and password").performClick()
        compose.onNodeWithText("Create link").performClick()
        compose.runOnIdle { checkYourEmail = true }
        compose.onNodeWithText("Check screen").assertExists()
        compose.onNodeWithText("Create screen").assertDoesNotExist()
    }

    @Test
    fun withTheFlagClearedAgainTheFlowReturnsToSignInFromTheCreateStage() {
        show()
        compose.onNodeWithText("Use email and password").performClick()
        compose.onNodeWithText("Create link").performClick()
        compose.runOnIdle { checkYourEmail = true }
        compose.runOnIdle { checkYourEmail = false }
        compose.onNodeWithText("Check screen").assertDoesNotExist()
        compose.onNodeWithText("Create screen").assertDoesNotExist()
        compose.onNodeWithText("Use email and password").assertExists()
    }

    @Test
    fun systemBackWhileTheCheckYourEmailScreenShowsLeavesTheFlowAtSignIn() {
        show()
        compose.onNodeWithText("Use email and password").performClick()
        compose.onNodeWithText("Create link").performClick()
        compose.runOnIdle { checkYourEmail = true }
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.hasEnabledCallbacks() shouldBe false }
        systemBack()
        compose.runOnIdle { checkYourEmail = false }
        compose.onNodeWithText("Use email and password").assertExists()
        compose.onNodeWithText("Email screen").assertDoesNotExist()
    }

    @Test
    fun theResetStageAlsoReturnsToSignInAfterTheFlag() {
        show()
        compose.onNodeWithText("Use email and password").performClick()
        compose.onNodeWithText("Forgot link").performClick()
        compose.runOnIdle { checkYourEmail = true }
        compose.runOnIdle { checkYourEmail = false }
        compose.onNodeWithText("Use email and password").assertExists()
    }

    // M2-49.5.4 (AUTH-09.3): the code step follows a password that was right for an account with two-step verification.

    // trace: M2-49.5.4 AUTH-09.3
    @Test
    fun theCodeScreenShowsWhenTheEmailScreenSaysACodeIsNeededAndTheFlagIsSpentOnce() {
        show()
        compose.onNodeWithText("Use email and password").performClick()
        compose.runOnIdle { secondFactorNeeded = true }
        compose.onNodeWithText("Code screen").assertExists()
        compose.onNodeWithText("Email screen").assertDoesNotExist()
        shown shouldBe 1
    }

    // trace: M2-49.5.4 AUTH-09.3
    @Test
    fun theCodeScreenStaysAfterTheFlagIsSpent() {
        show()
        compose.onNodeWithText("Use email and password").performClick()
        compose.runOnIdle { secondFactorNeeded = true }
        compose.waitForIdle()
        compose.onNodeWithText("Code screen").assertExists()
    }

    // trace: M2-49.5.4 AUTH-09.3
    @Test
    fun backFromTheCodeScreenReturnsToTheEmailScreen() {
        show()
        compose.onNodeWithText("Use email and password").performClick()
        compose.runOnIdle { secondFactorNeeded = true }
        compose.onNodeWithText("Code screen").performClick()
        compose.onNodeWithText("Email screen").assertExists()
        compose.onNodeWithText("Code screen").assertDoesNotExist()
    }

    // trace: M2-49.5.4 AUTH-09.3
    @Test
    fun systemBackFromTheCodeScreenReturnsToTheEmailScreen() {
        show()
        compose.onNodeWithText("Use email and password").performClick()
        compose.runOnIdle { secondFactorNeeded = true }
        compose.waitForIdle()
        systemBack()
        compose.onNodeWithText("Email screen").assertExists()
        compose.onNodeWithText("Code screen").assertDoesNotExist()
    }

    // trace: M2-49.5.4 AUTH-09.3
    @Test
    fun withoutTheFlagNoCodeScreenShows() {
        show()
        compose.onNodeWithText("Use email and password").performClick()
        compose.onNodeWithText("Code screen").assertDoesNotExist()
        shown shouldBe 0
    }

    // M2-163.5: the screens are entries of one saved back stack (checklist section 3).

    private fun openCreate() {
        compose.onNodeWithText("Use email and password").performClick()
        compose.onNodeWithText("Create link").performClick()
    }

    // trace: M2-163.5
    @Test
    fun aScreenUnderAnotherKeepsItsSavedState() {
        show()
        compose.onNodeWithText("Use email and password").performClick()
        compose.onNodeWithText("Taps 0").performClick()
        compose.onNodeWithText("Create link").performClick()
        systemBack()
        compose.onNodeWithText("Taps 1").assertExists()
    }

    // trace: M2-163.5
    @Test
    fun aScreenThatBackLeftStartsAfresh() {
        show()
        compose.onNodeWithText("Use email and password").performClick()
        compose.onNodeWithText("Taps 0").performClick()
        systemBack()
        compose.onNodeWithText("Use email and password").performClick()
        compose.onNodeWithText("Taps 0").assertExists()
    }

    // trace: M2-163.5
    @Test
    fun theBackStackIsRestoredAndBackStillReturnsOneScreen() {
        show()
        openCreate()
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("Create screen").assertExists()
        systemBack()
        compose.onNodeWithText("Email screen").assertExists()
        systemBack()
        compose.onNodeWithText("Use email and password").assertExists()
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.hasEnabledCallbacks() shouldBe false }
    }

    // trace: M2-163.5 AUTH-09.3
    @Test
    fun theCodeScreenIsRestoredOverTheScreenThatAsked() {
        show()
        compose.onNodeWithText("Use email and password").performClick()
        compose.runOnIdle { secondFactorNeeded = true }
        compose.waitForIdle()
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("Code screen").assertExists()
        systemBack()
        compose.onNodeWithText("Email screen").assertExists()
    }

    // trace: M2-314 AUTH-09.3
    @Test
    fun aCodeStepThatEndsAfterARestoreReturnsToTheEmailScreenAndSaysSo() {
        show()
        compose.onNodeWithText("Use email and password").performClick()
        compose.runOnIdle { secondFactorNeeded = true }
        compose.waitForIdle()
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("Code expired").performClick()
        compose.onNodeWithText("Email screen").assertExists()
        ended shouldBe listOf(true)
    }

    // trace: M2-314 AUTH-09.3

    /** "Create account" stays usable while the password sign-in runs, so the code step can come over it. */
    @Test
    fun aCodeStepThatEndsOverCreateAccountReturnsToTheEmailScreen() {
        show()
        openCreate()
        compose.runOnIdle { secondFactorNeeded = true }
        compose.onNodeWithText("Code expired").performClick()
        compose.onNodeWithText("Email screen").assertExists()
        ended shouldBe listOf(true)
    }

    // trace: M2-314 AUTH-09.3
    @Test
    fun aCodeStepThatEndsOverSignInSaysSoThere() {
        show()
        compose.runOnIdle { secondFactorNeeded = true }
        compose.onNodeWithText("Code expired").performClick()
        compose.onNodeWithText("Use email and password").assertExists()
        ended shouldBe listOf(false)
    }

    // trace: M2-163.5
    @Test
    fun theCheckYourEmailScreenIsNotSavedAndARestoreLandsOnSignIn() {
        show()
        openCreate()
        compose.runOnIdle { flagInMemory(true) }
        compose.onNodeWithText("Check screen").assertExists()
        restoration.emulateSavedInstanceStateRestore() // as after process death: the flag lived in memory only
        compose.onNodeWithText("Check screen").assertDoesNotExist()
        compose.onNodeWithText("Use email and password").assertExists()
    }

    // trace: M2-163.5
    @Test
    fun aLateCallFromAScreenThatIsNoLongerOnTopOpensNothing() {
        show()
        compose.onNodeWithText("Use email and password").performClick()
        compose.onNodeWithText("Forgot link").performClick()
        compose.runOnIdle { staleCreate() }
        compose.onNodeWithText("Reset screen").assertExists()
        compose.onNodeWithText("Create screen").assertDoesNotExist()
    }

    // trace: M2-163.5
    @Test
    fun twoBacksBeforeTheNextFrameStopAtSignIn() {
        show()
        compose.onNodeWithText("Use email and password").performClick()
        compose.runOnIdle {
            compose.activity.onBackPressedDispatcher.onBackPressed()
            compose.activity.onBackPressedDispatcher.onBackPressed()
        }
        compose.onNodeWithText("Use email and password").assertExists()
    }

    // trace: M2-163.5
    @Test
    fun aSecondBackFromTheCreateScreenReturnsOnlyOneScreen() {
        show()
        openCreate()
        compose.runOnIdle {
            createBack()
            createBack()
        }
        compose.onNodeWithText("Email screen").assertExists()
    }

    // trace: M2-163.5 AUTH-09.3
    @Test
    fun theCodeScreenOverSignInReturnsThere() {
        show()
        compose.runOnIdle { secondFactorNeeded = true }
        compose.onNodeWithText("Code screen").assertExists()
        systemBack()
        compose.onNodeWithText("Use email and password").assertExists()
    }

    // The screens swap at once, as before: no screen stays on, with its buttons and back handler, while the next shows.
    private fun framesAfter(action: () -> Unit) {
        compose.mainClock.autoAdvance = false
        action()
        compose.waitForIdle() // the change reaches the composition; the clock, and so any animation, stands still
        repeat(FRAMES) { compose.mainClock.advanceTimeByFrame() }
    }

    // trace: M2-163.5
    @Test
    fun theScreenLeftIsGoneAtOnce() {
        show()
        framesAfter { compose.onNodeWithText("Use email and password").performClick() }
        compose.onNodeWithText("Use email and password").assertDoesNotExist()
        framesAfter { systemBack() }
        compose.onNodeWithText("Email screen").assertDoesNotExist()
    }

    // trace: M2-163.5 AUTH-09.3
    @Test
    fun aQuickSecondBackAfterTheCodeScreenReachesTheFlow() {
        show()
        compose.onNodeWithText("Use email and password").performClick()
        compose.runOnIdle { secondFactorNeeded = true }
        compose.onNodeWithText("Code screen").assertExists()
        framesAfter { systemBack() }
        framesAfter { systemBack() }
        compose.onNodeWithText("Use email and password").assertExists()
    }
}

private const val FRAMES = 10
