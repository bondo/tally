package dk.bjarkebjarke.tally.account

import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.SavedStateHandle
import dk.bjarkebjarke.tally.TallyAppNoOps
import dk.bjarkebjarke.tally.domain.account.AccountProfile
import dk.bjarkebjarke.tally.domain.session.PasswordAccount
import dk.bjarkebjarke.tally.domain.session.SecondFactor
import dk.bjarkebjarke.tally.domain.session.SignOut
import dk.bjarkebjarke.tally.domain.session.TotpAnswer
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// trace: M2-181.1
// trace: M2-49.5.5 AUTH-09.1
// trace: M2-49.5.3 AUTH-09.4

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

    // R1-01: nobody is signed in when the activity builds the view model; the password sign-in comes later.
    private var totpProfile = AccountProfile(null, null)
    private val authentication = FakeAuthentication()
    private val account =
        AccountViewModel(
            FakeAccountProfiles(AccountProfile("Sam Jensen", "sam@example.com", hasPassword = true)),
            FakeCrashReports(),
            SignOut(
                connectivity,
                FakeLocalUserData(),
                authentication,
                FakeGoogleCredentials(),
                CoroutineScope(SupervisorJob()),
            ),
            idleDeleteAccount(connectivity),
            FakeSessionState(),
        )
    private val factor =
        FakeTotpMultiFactor(TotpSetup(TotpSecret.parse("JBSWY3DPEHPK3PXP")!!, "sam@example.com"))
    private val screens =
        AccountScreens(
            account,
            ProfileModels(
                YourNameViewModel(FakeProfileRepository(), connectivity, SavedStateHandle()),
                HouseholdRowViewModel(householdMember(), FakeHouseholdDetails()),
            ),
            idleDeleteAccountViewModel(connectivity),
            idleExportViewModel(connectivity),
            changePassword,
            TwoStepModels(
                TotpEnrolViewModel(factor, TotpKeyNote(), FakeSessionState()) { totpProfile },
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
        compose.onNodeWithContentDescription("Account").performClick()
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
}
