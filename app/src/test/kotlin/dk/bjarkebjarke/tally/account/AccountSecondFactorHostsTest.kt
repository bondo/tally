package dk.bjarkebjarke.tally.account

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import dk.bjarkebjarke.tally.TallyAppNoOps
import dk.bjarkebjarke.tally.domain.account.AccountProfile
import dk.bjarkebjarke.tally.domain.session.PasswordAccount
import dk.bjarkebjarke.tally.domain.session.PasswordAnswer
import dk.bjarkebjarke.tally.domain.session.SecondFactor
import dk.bjarkebjarke.tally.domain.session.SignOut
import dk.bjarkebjarke.tally.domain.session.TotpAnswer
import dk.bjarkebjarke.tally.domain.session.TotpSecret
import dk.bjarkebjarke.tally.domain.session.TotpSetup
import dk.bjarkebjarke.tally.domain.start.StartStep
import dk.bjarkebjarke.tally.secondfactor.SECOND_FACTOR_CODE_TAG
import dk.bjarkebjarke.tally.secondfactor.SECOND_FACTOR_TITLE_TAG
import dk.bjarkebjarke.tally.secondfactor.SECOND_FACTOR_VERIFY_TAG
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
import dk.bjarkebjarke.tally.totp.TotpEnrolViewModel
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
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

/** M2-49.5.6 (class A): Change password and Delete account show the code screen when their sign-in needs a code. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en")
class AccountSecondFactorHostsTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val connectivity = FakeConnectivity()
    private val passwords =
        FakePasswordAuthentication().apply {
            reauthenticateAnswer =
                PasswordAnswer.SecondFactorRequired
        }
    private val resolver = FakeSecondFactorResolver()
    private val changePassword =
        ChangePasswordViewModel(PasswordAccount(connectivity, passwords, NothingToClear) { 0L })
    private val deleteAccount =
        idleDeleteAccountViewModel(connectivity, reauthAnswer = PasswordAnswer.SecondFactorRequired)

    @Before
    fun mainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetDispatcher() = Dispatchers.resetMain()

    private fun openAccount() {
        val account =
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
        val screens =
            AccountScreens(
                account,
                YourNameViewModel(FakeProfileRepository(), connectivity),
                deleteAccount,
                idleExportViewModel(connectivity),
                changePassword,
                TwoStepModels(
                    TotpEnrolViewModel(
                        FakeTotpMultiFactor(TotpSetup(TotpSecret.parse("JBSWY3DPEHPK3PXP")!!, "sam@example.com")),
                    ) { AccountProfile(null, null) },
                    SecondFactorViewModel(SecondFactor(connectivity, resolver)),
                ),
            )
        compose.setContent {
            TallyAppNoOps(
                StartUiState.Ready(StartStep.Home),
                account = { onBack, onChangePassword, onTurnOnTwoStep, onHousehold ->
                    screens.Account(onBack, onChangePassword, onTurnOnTwoStep, onHousehold)
                },
                changePassword = { onClose -> screens.ChangePassword(onClose) },
                avatarInitial = { "S" },
            )
        }
        compose.onNodeWithContentDescription("Account").performClick()
    }

    private fun atTheCodeStepOfChangePassword() {
        openAccount()
        compose.onNodeWithText("Change password").performClick()
        compose.onAllNodes(hasSetTextAction())[0].performTextInput("old password 1")
        compose.onAllNodes(hasSetTextAction())[1].performTextInput("a new password 2")
        compose.onNodeWithTag(CHANGE_PASSWORD_BUTTON_TAG).performClick()
        compose.waitForIdle()
    }

    private fun atTheCodeStepOfDeleteAccount() {
        openAccount()
        compose.onNodeWithText("Delete account").performScrollTo().performClick()
        compose.waitForIdle()
        deleteAccount.confirm()
        deleteAccount.passwordChanged("secret")
        deleteAccount.submitPassword()
        compose.waitForIdle()
    }

    private fun enterCode() {
        compose.onNodeWithTag(SECOND_FACTOR_CODE_TAG).performTextInput("482193")
        compose.onNodeWithTag(SECOND_FACTOR_VERIFY_TAG).performClick()
        compose.waitForIdle()
    }

    @Test
    fun changePasswordShowsTheCodeScreenInsteadOfTheFormAndSetsNothingYet() {
        atTheCodeStepOfChangePassword()
        compose.onNodeWithTag(SECOND_FACTOR_TITLE_TAG).assertExists()
        compose.onNodeWithTag(CHANGE_PASSWORD_TITLE_TAG).assertDoesNotExist()
        passwords.steps shouldBe listOf("reauthenticate")
    }

    @Test
    fun changePasswordSetsTheNewPasswordWhenTheCodeIsAcceptedAndAccountSaysSo() {
        atTheCodeStepOfChangePassword()
        enterCode()
        resolver.codes shouldBe listOf("482193")
        passwords.passwords shouldBe listOf("old password 1", "a new password 2")
        compose.onNodeWithTag(SECOND_FACTOR_TITLE_TAG).assertDoesNotExist()
        compose.onNodeWithText("Password changed").assertExists()
    }

    @Test
    fun backFromTheCodeScreenReturnsToTheChangePasswordFormWithItsFields() {
        atTheCodeStepOfChangePassword()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithTag(CHANGE_PASSWORD_TITLE_TAG).assertExists()
        compose.onNodeWithTag(SECOND_FACTOR_TITLE_TAG).assertDoesNotExist()
        passwords.steps shouldBe listOf("reauthenticate")
    }

    @Test
    fun anExpiredCodeReturnsToTheFormWithItsOwnMessageAndSetsNothing() {
        resolver.answer = TotpAnswer.NotSignedIn
        atTheCodeStepOfChangePassword()
        enterCode()
        compose.onNodeWithTag(CHANGE_PASSWORD_TITLE_TAG).assertExists()
        compose
            .onNodeWithText("Two-step verification was not finished, so your password was not changed. Try again.")
            .assertExists()
        passwords.steps shouldBe listOf("reauthenticate")
    }

    @Test
    fun deleteAccountShowsTheCodeScreenInsteadOfAccountAndDeletesNothingYet() {
        atTheCodeStepOfDeleteAccount()
        compose.onNodeWithTag(SECOND_FACTOR_TITLE_TAG).assertExists()
        compose.onNodeWithText("Delete account").assertDoesNotExist()
        deleteAccount.uiState.value.step shouldBe DeleteAccountStep.Password
    }

    @Test
    fun deleteAccountRunsTheDeletionWhenTheCodeIsAccepted() {
        atTheCodeStepOfDeleteAccount()
        enterCode()
        resolver.codes shouldBe listOf("482193")
        compose.onNodeWithTag(SECOND_FACTOR_TITLE_TAG).assertDoesNotExist()
        deleteAccount.uiState.value shouldBe DeleteAccountUiState()
    }

    @Test
    fun backFromTheCodeScreenReturnsToTheDeletePromptWithItsPassword() {
        atTheCodeStepOfDeleteAccount()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithTag(SECOND_FACTOR_TITLE_TAG).assertDoesNotExist()
        deleteAccount.uiState.value.step shouldBe DeleteAccountStep.Password
        deleteAccount.uiState.value.password shouldBe "secret"
    }

    @Test
    fun anExpiredCodeReturnsToTheDeletePromptWithItsOwnMessage() {
        resolver.answer = TotpAnswer.NotSignedIn
        atTheCodeStepOfDeleteAccount()
        enterCode()
        compose
            .onNodeWithText("Two-step verification was not finished, so the deletion did not go on. Try again.")
            .assertExists()
        deleteAccount.uiState.value.error shouldBe DeleteAccountError.SecondFactorExpired
    }
}
