package dk.bjarkebjarke.tally.account

import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import dk.bjarkebjarke.tally.TallyAppNoOps
import dk.bjarkebjarke.tally.domain.account.AccountProfile
import dk.bjarkebjarke.tally.domain.session.PasswordAccount
import dk.bjarkebjarke.tally.domain.session.SecondFactor
import dk.bjarkebjarke.tally.domain.session.SignOut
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
import dk.bjarkebjarke.tally.testing.FakeLocalUserData
import dk.bjarkebjarke.tally.testing.FakePasswordAuthentication
import dk.bjarkebjarke.tally.testing.FakeProfileRepository
import dk.bjarkebjarke.tally.testing.FakeSecondFactorResolver
import dk.bjarkebjarke.tally.testing.FakeTotpMultiFactor
import dk.bjarkebjarke.tally.testing.NothingToClear
import dk.bjarkebjarke.tally.totp.TOTP_WARNING_TAG
import dk.bjarkebjarke.tally.totp.TotpEnrolViewModel
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// trace: M2-49.5.5 AUTH-09.1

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
    private val account =
        AccountViewModel(
            FakeAccountProfiles(AccountProfile("Sam Jensen", "sam@example.com", hasPassword = true)),
            FakeCrashReports(),
            SignOut(
                connectivity,
                FakeLocalUserData(),
                FakeAuthentication(),
                FakeGoogleCredentials(),
                CoroutineScope(SupervisorJob()),
            ),
        )
    private val screens =
        AccountScreens(
            account,
            YourNameViewModel(FakeProfileRepository(), connectivity),
            idleDeleteAccountViewModel(connectivity),
            idleExportViewModel(connectivity),
            changePassword,
            TwoStepModels(
                TotpEnrolViewModel(
                    FakeTotpMultiFactor(TotpSetup(TotpSecret.parse("JBSWY3DPEHPK3PXP")!!, "sam@example.com")),
                ) {
                    totpProfile
                },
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
}
