package dk.bjarkebjarke.tally.account

import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.compose.LocalLifecycleOwner
import dk.bjarkebjarke.tally.TallyAppNoOps
import dk.bjarkebjarke.tally.domain.account.AccountProfile
import dk.bjarkebjarke.tally.domain.account.OwnLists
import dk.bjarkebjarke.tally.domain.session.LocalUserData
import dk.bjarkebjarke.tally.domain.session.PasswordAccount
import dk.bjarkebjarke.tally.domain.session.SecondFactor
import dk.bjarkebjarke.tally.domain.session.SignOut
import dk.bjarkebjarke.tally.domain.session.TotpAnswer
import dk.bjarkebjarke.tally.domain.session.TotpCode
import dk.bjarkebjarke.tally.domain.session.TotpMultiFactor
import dk.bjarkebjarke.tally.domain.session.TotpSecret
import dk.bjarkebjarke.tally.domain.session.TotpSetup
import dk.bjarkebjarke.tally.domain.start.StartStep
import dk.bjarkebjarke.tally.secondfactor.SecondFactorViewModel
import dk.bjarkebjarke.tally.start.StartUiState
import dk.bjarkebjarke.tally.testing.FakeAccountProfiles
import dk.bjarkebjarke.tally.testing.FakeAuthentication
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakeCrashReports
import dk.bjarkebjarke.tally.testing.FakeGoogleCredentials
import dk.bjarkebjarke.tally.testing.FakeHouseholdDetails
import dk.bjarkebjarke.tally.testing.FakeLocalUserData
import dk.bjarkebjarke.tally.testing.FakePasswordAuthentication
import dk.bjarkebjarke.tally.testing.FakeProfileRepository
import dk.bjarkebjarke.tally.testing.FakeSecondFactorResolver
import dk.bjarkebjarke.tally.testing.FakeSessionState
import dk.bjarkebjarke.tally.testing.FakeTotpMultiFactor
import dk.bjarkebjarke.tally.testing.NothingToClear
import dk.bjarkebjarke.tally.totp.TOTP_CODE_TAG
import dk.bjarkebjarke.tally.totp.TOTP_SIGN_IN_AGAIN_TAG
import dk.bjarkebjarke.tally.totp.TOTP_TURN_OFF_TAG
import dk.bjarkebjarke.tally.totp.TOTP_TURN_ON_TAG
import dk.bjarkebjarke.tally.totp.TOTP_WARNING_TAG
import dk.bjarkebjarke.tally.totp.TotpEnrolViewModel
import dk.bjarkebjarke.tally.totp.TotpKeyNote
import dk.bjarkebjarke.tally.totp.TotpTurnOffViewModel
import dk.bjarkebjarke.tally.totp.TwoStepModels
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// trace: M2-181.1
// trace: M2-180.6
// trace: M2-49.5.5 AUTH-09.1
// trace: M2-49.5.3 AUTH-09.4

private const val BACK_ANIMATING_MS = 100L

/** M1-22.3 (AUTH-11, wireframes 18, 32): Account and Change password with their view models, as the app hosts them. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en")
class AccountScreensTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val connectivity = FakeConnectivity()
    private val passwords = FakePasswordAuthentication()
    private val changePassword =
        ChangePasswordViewModel(PasswordAccount(connectivity, passwords, NothingToClear) { 0L })

    /** A test sets one to hold an answer back and completes it when that answer is to come (M2-180.6). */
    private var heldWrites: CompletableDeferred<Unit>? = null
    private var heldTurnOn: CompletableDeferred<Unit>? = null
    private val check = CompletableDeferred<Unit>() // holds every Delete account check of this class
    private val session = FakeSessionState(signedIn = true)
    private val userData = FakeLocalUserData()
    private val slowUserData =
        object : LocalUserData by userData {
            override suspend fun awaitPendingWrites(): Boolean {
                val held = heldWrites ?: return userData.awaitPendingWrites()
                held.await()
                return false // not all sent: the answer is the question
            }
        }
    private val deleteAccount =
        DeleteAccountViewModel(
            idleDeleteAccount(connectivity, IdleServer(hold = check, ownLists = OwnLists.Waiting)),
            FakeAccountProfiles(AccountProfile("Sam", "sam@example.com", hasPassword = true)),
            FakeSessionState(),
        )

    // R1-01: nobody is signed in when the activity builds the view model; the password sign-in comes later.
    private var totpProfile = AccountProfile(null, null)
    private val authentication = FakeAuthentication()
    private val account =
        AccountViewModel(
            FakeAccountProfiles(AccountProfile("Sam Jensen", "sam@example.com", hasPassword = true)),
            FakeCrashReports(),
            SignOut(
                connectivity,
                slowUserData,
                authentication,
                FakeGoogleCredentials(),
                CoroutineScope(SupervisorJob()),
            ),
            idleDeleteAccount(connectivity),
            FakeSessionState(),
        )
    private val factor =
        FakeTotpMultiFactor(TotpSetup(TotpSecret.parse("JBSWY3DPEHPK3PXP")!!, "sam@example.com"))
    private val slowFactor =
        object : TotpMultiFactor by factor {
            override suspend fun finishEnrollment(code: TotpCode): TotpAnswer {
                heldTurnOn?.await()
                return factor.finishEnrollment(code)
            }
        }
    private val totpEnrol = TotpEnrolViewModel(slowFactor, TotpKeyNote(), session) { totpProfile }
    private val screens =
        AccountScreens(
            account,
            ProfileModels(
                YourNameViewModel(FakeProfileRepository(), connectivity, SavedStateHandle()),
                HouseholdRowViewModel(householdMember(), FakeHouseholdDetails()),
            ),
            deleteAccount,
            idleExportViewModel(connectivity),
            changePassword,
            TwoStepModels(
                totpEnrol,
                TotpTurnOffViewModel(factor) { AccountProfile("Sam Jensen", "sam@example.com", hasPassword = true) },
                SecondFactorViewModel(SecondFactor(connectivity, FakeSecondFactorResolver())),
            ),
        )

    private fun typeAndChange(new: String) {
        compose.onAllNodes(hasSetTextAction())[0].performTextInput("old password 1")
        compose.onAllNodes(hasSetTextAction())[1].performTextInput(new)
    }

    private fun openAccount() {
        compose.setContent {
            TallyAppNoOps(
                StartUiState.Ready(StartStep.Home),
                household = { Text("household stub") },
                account = { onBack, onChangePassword, onTurnOnTwoStep, onHousehold ->
                    screens.Account(onBack, onChangePassword, onTurnOnTwoStep, onHousehold)
                },
                changePassword = { onClose -> screens.ChangePassword(onClose) },
                totpEnrol = { onClose -> screens.TotpEnrol(onClose) },
                avatarInitial = { "S" },
            )
        }
        visitAccount()
    }

    @Test
    fun backKeepsNothingAndAChangedPasswordReturnsToAccountWithPasswordChanged() {
        openAccount()
        compose.onNodeWithText("Change password").performClick()
        typeAndChange("short")
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Password changed").assertDoesNotExist()
        changePassword.uiState.value shouldBe ChangePasswordUiState() // the typed passwords are gone
        compose.onNodeWithText("Change password").performClick()
        typeAndChange("a new password 2")
        compose.onNodeWithTag(CHANGE_PASSWORD_BUTTON_TAG).performClick()
        compose.waitForIdle()
        passwords.passwords shouldBe listOf("old password 1", "a new password 2")
        compose.onNodeWithTag(CHANGE_PASSWORD_TITLE_TAG).assertDoesNotExist()
        compose.onNodeWithText("Password changed").assertExists()
        account.uiState.value.passwordChanged shouldBe false
    }

    /** A change that Firebase answers after Back (the form left while busy) is told on Account. */
    @Test
    fun aChangeThatEndsAfterBackIsToldOnAccount() {
        openAccount()
        changePassword.currentPasswordChanged("old password 1")
        changePassword.newPasswordChanged("a new password 2")
        changePassword.changePassword()
        compose.onNodeWithText("Password changed").assertExists()
        changePassword.uiState.value shouldBe ChangePasswordUiState()
    }

    /** R1-01 on #624: a cancelled back swipe only peeks at Account; the form keeps what was typed until a real Back. */
    @Test
    fun aCancelledBackSwipeKeepsTheForm() {
        openAccount()
        compose.onNodeWithText("Change password").performClick()
        typeAndChange("short")
        val dispatcher = compose.activity.onBackPressedDispatcher
        compose.runOnUiThread {
            dispatcher.dispatchOnBackStarted(BackEventCompat(0f, 0f, 0f, BackEventCompat.EDGE_LEFT))
            dispatcher.dispatchOnBackProgressed(BackEventCompat(90f, 0f, 0.3f, BackEventCompat.EDGE_LEFT))
        }
        compose.waitForIdle() // Account is drawn under the swipe
        compose.runOnUiThread(dispatcher::dispatchOnBackCancelled)
        compose.waitForIdle()
        changePassword.uiState.value shouldBe ChangePasswordUiState("old password 1", "short")
    }

    /** M2-181.1 (wireframe 18): the row is named by the signed-in user's household and opens the household screen. */
    @Test
    fun theHouseholdRowOpensTheHouseholdScreen() {
        openAccount()
        compose.onNodeWithText("Vestergade 12").assertExists()
        compose.onNodeWithText("Household").performScrollTo().performClick()
        compose.onNodeWithText("household stub").assertExists()
    }

    /** M2-49.5.5 (AUTH-09.1, wireframe 29): the two-step entry opens the real warning over Account; Cancel returns. */
    @Test
    fun theTwoStepEntryOpensTheWarningAndCancelReturnsToAccount() {
        openAccount()
        totpProfile = AccountProfile("Sam Jensen", "sam@example.com", hasPassword = true)
        compose.onNodeWithText("Turn on two-step verification").performClick()
        compose.onNodeWithTag(TOTP_WARNING_TAG).assertExists()
        compose.onNodeWithText("Cancel").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(TOTP_WARNING_TAG).assertDoesNotExist()
        compose.onNodeWithText("Turn on two-step verification").assertExists()
    }

    /** R2-01: a Google account signed in after the model was built is not offered the step: no warning. */
    @Test
    fun aGoogleAccountTappingTheRowIsNotShownTheWarning() {
        openAccount()
        totpProfile = AccountProfile("Sam Jensen", "sam@gmail.com", hasPassword = false)
        compose.onNodeWithText("Turn on two-step verification").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(TOTP_WARNING_TAG).assertDoesNotExist()
    }

    private fun enrol() {
        totpProfile = AccountProfile("Sam Jensen", "sam@example.com", hasPassword = true)
        compose.onNodeWithText("Turn on two-step verification").performClick()
        compose.onNodeWithText("Continue").performClick()
        compose.onNodeWithTag(TOTP_CODE_TAG).performTextInput("123456")
        compose.onNodeWithTag(TOTP_TURN_ON_TAG).performScrollTo().performClick()
        compose.waitForIdle()
    }

    /** M2-49.5.3 (AUTH-09.1): a turned-on factor is told on Account, and the entry then offers to turn it off. */
    @Test
    fun aTurnedOnFactorIsToldOnAccountAndTheEntryOffersTurnOff() {
        openAccount()
        enrol()
        compose.onNodeWithText("Two-step verification is on").assertExists()
        compose.onNodeWithText("Turn off two-step verification").assertExists()
        compose.onNodeWithText("Turn on two-step verification").assertDoesNotExist()
    }

    /** M2-49.5.3 (AUTH-09.4): turning it off asks first; Cancel leaves it on, confirming turns it off and says so. */
    @Test
    fun turningOffAsksFirstThenSaysSoOnAccount() {
        factor.enrolled = true
        openAccount()
        compose.onNodeWithText("Turn off two-step verification").performClick()
        compose.onNodeWithTag(TOTP_TURN_OFF_TAG).assertExists()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithTag(TOTP_TURN_OFF_TAG).assertDoesNotExist()
        factor.enrolled shouldBe true
        compose.onNodeWithText("Turn off two-step verification").performClick()
        compose.onNodeWithText("Turn off").performClick()
        compose.waitForIdle()
        factor.enrolled shouldBe false
        compose.onNodeWithText("Two-step verification is off").assertExists()
        compose.onNodeWithText("Turn on two-step verification").assertExists()
    }

    /** M2-49.5.3 (AUTH-09.4, negative): without a recent sign-in the factor stays on and the dialog offers sign-in. */
    @Test
    fun aTurnOffWithoutARecentSignInStaysOnAndOffersSigningInAgain() {
        factor.enrolled = true
        factor.unenrollAnswer = TotpAnswer.RecentLoginRequired
        openAccount()
        compose.onNodeWithText("Turn off two-step verification").performClick()
        compose.onNodeWithText("Turn off").performClick()
        compose.waitForIdle()
        factor.enrolled shouldBe true
        compose.onNodeWithText("Sign in again, then try once more").assertExists()
        compose.onNodeWithTag(TOTP_SIGN_IN_AGAIN_TAG).assertExists()
        authentication.steps shouldBe emptyList()
        compose.onNodeWithTag(TOTP_SIGN_IN_AGAIN_TAG).performClick()
        compose.waitForIdle()
        authentication.steps shouldBe listOf("signOut")
    }

    /** M2-49.5.3 (AUTH-09.1, negative): a turn-on answered the same way stays off and offers signing in again. */
    @Test
    fun aTurnOnWithoutARecentSignInOffersSigningInAgain() {
        factor.startAnswer = TotpAnswer.RecentLoginRequired
        openAccount()
        totpProfile = AccountProfile("Sam Jensen", "sam@example.com", hasPassword = true)
        compose.onNodeWithText("Turn on two-step verification").performClick()
        compose.onNodeWithText("Continue").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Sign in again, then try once more").assertExists()
        factor.enrolled shouldBe false
        compose.onNodeWithTag(TOTP_SIGN_IN_AGAIN_TAG).performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(TOTP_WARNING_TAG).assertDoesNotExist()
        authentication.steps shouldBe listOf("signOut")
    }

    /** R1-02: Cancel then reopening shows no error of the earlier attempt, and no sign-in-again offer. */
    @Test
    fun reopeningTheTurnOffDialogShowsNoErrorOfTheEarlierAttempt() {
        factor.enrolled = true
        factor.unenrollAnswer = TotpAnswer.NoConnection
        openAccount()
        compose.onNodeWithText("Turn off two-step verification").performClick()
        compose.onNodeWithText("Turn off").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("This needs a connection").assertExists()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Turn off two-step verification").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(TOTP_TURN_OFF_TAG).assertExists()
        compose.onNodeWithText("This needs a connection").assertDoesNotExist()
        factor.unenrollAnswer = TotpAnswer.RecentLoginRequired
        compose.onNodeWithText("Turn off").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Turn off two-step verification").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(TOTP_SIGN_IN_AGAIN_TAG).assertDoesNotExist()
    }

    /** R1-03 (negative): any other error shows its line and no sign-in-again offer; the factor stays on. */
    @Test
    fun anotherErrorOfTurningOffOffersNoSignInAgain() {
        factor.enrolled = true
        factor.unenrollAnswer = TotpAnswer.Failed
        openAccount()
        compose.onNodeWithText("Turn off two-step verification").performClick()
        compose.onNodeWithText("Turn off").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Two-step verification could not be turned off. Try again.").assertExists()
        compose.onNodeWithTag(TOTP_SIGN_IN_AGAIN_TAG).assertDoesNotExist()
        factor.enrolled shouldBe true
    }

    /** R1-03: nobody signed in any more closes the dialog. */
    @Test
    fun aTurnOffWithNobodySignedInClosesTheDialog() {
        factor.enrolled = true
        factor.unenrollAnswer = TotpAnswer.NotSignedIn
        openAccount()
        compose.onNodeWithText("Turn off two-step verification").performClick()
        compose.onNodeWithText("Turn off").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(TOTP_TURN_OFF_TAG).assertDoesNotExist()
    }

    /** R1-03: a code that Firebase wants a recent sign-in for offers signing in again on the code step too. */
    @Test
    fun theCodeStepOffersSigningInAgainWithoutARecentSignIn() {
        factor.finishAnswer = TotpAnswer.RecentLoginRequired
        openAccount()
        enrol()
        compose.onNodeWithText("Sign in again, then try once more").assertExists()
        factor.enrolled shouldBe false
        compose.onNodeWithTag(TOTP_SIGN_IN_AGAIN_TAG).performScrollTo().performClick()
        compose.waitForIdle()
        authentication.steps shouldBe listOf("signOut")
    }

    private fun back() {
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitForIdle()
    }

    private fun visitAccount() {
        compose.onNodeWithContentDescription("Account").performClick()
        compose.waitForIdle()
    }

    private fun tap(text: String) {
        compose.onNodeWithText(text).performScrollTo().performClick()
        compose.waitForIdle()
    }

    private fun answer(held: CompletableDeferred<Unit>) {
        compose.runOnUiThread { held.complete(Unit) }
        compose.waitForIdle()
    }

    @Test
    fun aDeleteAccountCheckAnsweredAfterBackOpensNoDialog() {
        openAccount()
        tap("Delete account")
        back()
        answer(check)
        visitAccount()
        compose.onNodeWithTag(DELETE_ACCOUNT_DIALOG_TAG).assertDoesNotExist()
        deleteAccount.uiState.value shouldBe DeleteAccountUiState()
    }

    @Test
    fun aDeleteAccountCheckAnsweredAfterTheNextVisitHasBegunOpensNoDialog() {
        openAccount()
        tap("Delete account")
        back()
        visitAccount()
        answer(check)
        compose.onNodeWithTag(DELETE_ACCOUNT_DIALOG_TAG).assertDoesNotExist()
        tap("Delete account") // the button is free and a new check is shown as usual
        compose.onNodeWithTag(DELETE_ACCOUNT_DIALOG_TAG).assertExists()
    }

    @Test
    fun aSignOutQuestionAnsweredAfterBackIsNotAskedAtTheNextVisit() {
        val held = CompletableDeferred<Unit>().also { heldWrites = it }
        openAccount()
        tap("Sign out")
        back()
        answer(held)
        visitAccount()
        compose.onNodeWithTag(SIGN_OUT_QUESTION_TAG).assertDoesNotExist()
        account.uiState.value.signingOut shouldBe false
    }

    @Test
    fun whatAnswersOnTheScreenOpensItsDialog() {
        val held = CompletableDeferred<Unit>().also { heldWrites = it }
        openAccount()
        tap("Sign out")
        answer(held)
        compose.onNodeWithTag(SIGN_OUT_QUESTION_TAG).assertExists()
        compose.onNodeWithText("Cancel").performClick()
        tap("Delete account")
        answer(check)
        compose.onNodeWithTag(DELETE_ACCOUNT_DIALOG_TAG).assertExists()
    }

    private fun sendCode(): CompletableDeferred<Unit> {
        val held = CompletableDeferred<Unit>().also { heldTurnOn = it }
        openAccount()
        enrol()
        return held
    }

    private fun assertToldOn() {
        compose.onNodeWithText("Two-step verification is on").assertExists()
        compose.onNodeWithText("Turn off two-step verification").assertExists()
        compose.onNodeWithText("Turn on two-step verification").assertDoesNotExist()
    }

    @Test
    fun aTurnOnAnsweredAfterBackIsToldOnAccountAndTheRowReadsTurnOff() {
        val held = sendCode()
        back()
        answer(held)
        assertToldOn()
    }

    /** The answer comes while the enrol screen is still animating away: it is told all the same. */
    @Test
    fun aTurnOnAnsweredWhileBackAnimatesIsToldOnAccount() {
        val held = sendCode()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithContentDescription("Back").performClick()
        compose.mainClock.advanceTimeBy(BACK_ANIMATING_MS)
        compose.runOnUiThread { held.complete(Unit) }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertToldOn()
    }

    /** Under a back swipe Account is drawn but only STARTED: the answer is the enrol screen's to follow. */
    @Test
    fun accountTellsNoTurnOnBeforeItIsOnTop() {
        val owner =
            object : LifecycleOwner {
                override val lifecycle = LifecycleRegistry.createUnsafe(this)
            }
        owner.lifecycle.currentState = Lifecycle.State.STARTED
        totpProfile = AccountProfile("Sam Jensen", "sam@example.com", hasPassword = true)
        totpEnrol.opened()
        totpEnrol.continueFromWarning()
        totpEnrol.codeChanged("123456")
        totpEnrol.turnOn()
        compose.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) { screens.Account({}, {}, {}, {}) }
        }
        compose.waitForIdle()
        totpEnrol.uiState.value.done shouldBe true
        compose.runOnUiThread { owner.lifecycle.currentState = Lifecycle.State.RESUMED }
        compose.waitForIdle()
        totpEnrol.uiState.value.done shouldBe false
        assertToldOn()
    }

    @Test
    fun aTurnOnAnsweredAwayFromAccountIsToldAtTheNextVisit() {
        val held = sendCode()
        back()
        back()
        answer(held)
        visitAccount()
        assertToldOn()
    }

    @Test
    fun aTurnOnAnsweredAfterASignOutIsNotToldToTheNextAccount() {
        val held = sendCode()
        back()
        back()
        compose.runOnUiThread { session.signedIn = false }
        compose.waitForIdle()
        compose.runOnUiThread { session.signedIn = true }
        answer(held)
        visitAccount()
        compose.onNodeWithText("Two-step verification is on").assertDoesNotExist()
    }

    /** A rotation is not leaving Account: what answered, or is about to, still shows. */
    @Test
    fun aConfigurationChangeDropsNoCheckAndNoQuestion() {
        val held = CompletableDeferred<Unit>().also { heldWrites = it }
        var shown by mutableStateOf(true)
        compose.setContent {
            if (shown) screens.Account({}, {}, {}, {}, changingConfigurations = { true })
        }
        tap("Delete account")
        tap("Sign out")
        shown = false
        compose.waitForIdle()
        answer(check)
        answer(held)
        shown = true
        compose.waitForIdle()
        compose.onNodeWithTag(DELETE_ACCOUNT_DIALOG_TAG).assertExists()
        account.uiState.value.question shouldBe SignOutQuestion.MayNotBeSent
    }

    @Test
    fun aRefusedTurnOnAnsweredAfterBackIsNotToldAsOn() {
        factor.finishAnswer = TotpAnswer.WrongCode
        val held = sendCode()
        back()
        answer(held)
        compose.onNodeWithText("Two-step verification is on").assertDoesNotExist()
        compose.onNodeWithText("Turn on two-step verification").assertExists()
    }

    // trace: M3-13.3.1 AUTH-04.5
    @Test
    fun aDeletionThatTakesDaysAndEndsInTheBackgroundClosesTheAppThen() {
        openAccount()
        tap("Delete account")
        answer(check)
        deleteAccount.confirm()
        deleteAccount.passwordChanged("correct horse battery")
        val activity = compose.activity
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        compose.waitForIdle()
        activity.isFinishing shouldBe false
        deleteAccount.submitPassword()
        compose.waitForIdle()
        activity.isFinishing shouldBe true
    }
}
