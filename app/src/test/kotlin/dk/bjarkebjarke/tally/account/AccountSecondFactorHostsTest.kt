package dk.bjarkebjarke.tally.account

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.SavedStateHandle
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.account.AccountProfile
import dk.bjarkebjarke.tally.domain.session.PasswordAccount
import dk.bjarkebjarke.tally.domain.session.PasswordAnswer
import dk.bjarkebjarke.tally.domain.session.SecondFactor
import dk.bjarkebjarke.tally.domain.session.SecondFactorResolver
import dk.bjarkebjarke.tally.domain.session.SignOut
import dk.bjarkebjarke.tally.domain.session.TotpAnswer
import dk.bjarkebjarke.tally.domain.session.TotpSecret
import dk.bjarkebjarke.tally.domain.session.TotpSetup
import dk.bjarkebjarke.tally.secondfactor.SECOND_FACTOR_CODE_TAG
import dk.bjarkebjarke.tally.secondfactor.SECOND_FACTOR_TITLE_TAG
import dk.bjarkebjarke.tally.secondfactor.SECOND_FACTOR_VERIFY_TAG
import dk.bjarkebjarke.tally.secondfactor.SecondFactorViewModel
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
import dk.bjarkebjarke.tally.totp.TotpEnrolViewModel
import dk.bjarkebjarke.tally.totp.TotpKeyNote
import dk.bjarkebjarke.tally.totp.TotpTurnOffViewModel
import dk.bjarkebjarke.tally.totp.TwoStepModels
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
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

// trace: M2-49.5.6.1 AUTH-04.4

/**
 * M2-49.5.6.1 (AUTH-04.4, AUTH-09.3, class A): Change password and Delete account show the code screen when their
 * password step answers that the account has two-step verification, and go on (or say so) with the code's answer.
 */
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
    private val profile = AccountProfile("Sam Jensen", "sam@example.com", hasPassword = true)
    private val factor = FakeTotpMultiFactor(TotpSetup(TotpSecret.parse("JBSWY3DPEHPK3PXP")!!, "sam@example.com"))
    private val codeModel = SecondFactorViewModel(SecondFactor(connectivity, resolver))
    private val screens = screensOver(codeModel)

    private fun screensOver(code: SecondFactorViewModel) =
        AccountScreens(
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
                idleDeleteAccount(connectivity),
                FakeSessionState(),
            ),
            ProfileModels(
                YourNameViewModel(FakeProfileRepository(), connectivity, SavedStateHandle()),
                HouseholdRowViewModel(householdMember(), FakeHouseholdDetails()),
            ),
            deleteAccount,
            idleExportViewModel(connectivity),
            changePassword,
            TwoStepModels(
                TotpEnrolViewModel(factor, TotpKeyNote(), FakeSessionState()) { profile },
                TotpTurnOffViewModel(factor) { profile },
                code,
            ),
        )

    private var closed = 0

    @Before
    fun mainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetDispatcher() = Dispatchers.resetMain()

    private fun showChangePassword(code: SecondFactorViewModel = codeModel) {
        compose.setContent { TallyTheme(false) { screensOver(code).ChangePassword { closed++ } } }
        compose.onAllNodes(hasSetTextAction())[0].performTextInput("old password 1")
        compose.onAllNodes(hasSetTextAction())[1].performTextInput("a new password 2")
        compose.onNodeWithTag(CHANGE_PASSWORD_BUTTON_TAG).performClick()
        compose.waitForIdle()
    }

    private fun showDeleteAccountPasswordStep() {
        compose.setContent { TallyTheme(false) { screens.Account({}, {}, {}, {}) } }
        deleteAccount.start()
        deleteAccount.confirm()
        deleteAccount.passwordChanged("old password 1")
        deleteAccount.submitPassword()
        compose.waitForIdle()
    }

    private fun enterCode() {
        compose.onNodeWithTag(SECOND_FACTOR_CODE_TAG).performTextInput("482193")
        compose.onNodeWithTag(SECOND_FACTOR_VERIFY_TAG).performClick()
        compose.waitForIdle()
    }

    @Test
    fun changePasswordShowsTheCodeScreenOverTheFormWhenTheAccountNeedsACode() {
        showChangePassword()
        compose.onNodeWithTag(SECOND_FACTOR_TITLE_TAG).assertExists()
        compose.onNodeWithTag(CHANGE_PASSWORD_TITLE_TAG).assertDoesNotExist()
        changePassword.uiState.value.secondFactorNeeded shouldBe false // spent once shown
        passwords.passwords shouldBe listOf("old password 1")
    }

    @Test
    fun changePasswordWithNoCodeNeededNeverShowsTheCodeScreen() {
        passwords.reauthenticateAnswer = PasswordAnswer.Done
        showChangePassword()
        compose.onNodeWithTag(SECOND_FACTOR_TITLE_TAG).assertDoesNotExist()
        passwords.passwords shouldBe listOf("old password 1", "a new password 2")
    }

    @Test
    fun changePasswordSetsTheNewPasswordOnceTheCodeIsAcceptedAndClosesTheForm() {
        showChangePassword()
        enterCode()
        resolver.codes shouldBe listOf("482193")
        passwords.passwords shouldBe listOf("old password 1", "a new password 2")
        closed shouldBe 1
    }

    @Test
    fun changePasswordBackFromTheCodeScreenKeepsTheFormAndSetsNothing() {
        showChangePassword()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithTag(CHANGE_PASSWORD_TITLE_TAG).assertExists()
        compose.onNodeWithTag(SECOND_FACTOR_TITLE_TAG).assertDoesNotExist()
        passwords.passwords shouldBe listOf("old password 1")
        closed shouldBe 0
    }

    @Test
    fun changePasswordWrongCodeStaysOnTheCodeScreenAndSetsNothing() {
        resolver.answer = TotpAnswer.WrongCode
        showChangePassword()
        enterCode()
        compose.onNodeWithText("That code is not right").assertExists()
        passwords.passwords shouldBe listOf("old password 1")
        closed shouldBe 0
    }

    @Test
    fun changePasswordWhenNothingWaitsForACodeTheFormShowsTheExpiredMessageAndSetsNothing() {
        resolver.answer = TotpAnswer.NotSignedIn
        showChangePassword()
        enterCode()
        compose.onNodeWithTag(CHANGE_PASSWORD_TITLE_TAG).assertExists()
        compose
            .onNodeWithText("Two-step verification was not finished, so your password was not changed. Try again.")
            .assertExists()
        changePassword.uiState.value.error shouldBe ChangePasswordError.SecondFactorExpired
        passwords.passwords shouldBe listOf("old password 1")
        closed shouldBe 0
    }

    @Test
    fun deleteAccountShowsTheCodeScreenOverAccountWhenThePasswordStepNeedsACode() {
        showDeleteAccountPasswordStep()
        compose.onNodeWithTag(SECOND_FACTOR_TITLE_TAG).assertExists()
        compose.onNodeWithTag(DELETE_ACCOUNT_PASSWORD_TAG).assertDoesNotExist()
        deleteAccount.uiState.value.secondFactorNeeded shouldBe false
        deleteAccount.uiState.value.step shouldBe DeleteAccountStep.Password
    }

    @Test
    fun deleteAccountRunsTheDeletionOnceTheCodeIsAccepted() {
        showDeleteAccountPasswordStep()
        enterCode()
        resolver.codes shouldBe listOf("482193")
        deleteAccount.uiState.value shouldBe DeleteAccountUiState() // deleted: nothing left to show
        compose.onNodeWithTag(SECOND_FACTOR_TITLE_TAG).assertDoesNotExist()
    }

    @Test
    fun deleteAccountBackFromTheCodeScreenReturnsToTheAccountWithThePromptAndDeletesNothing() {
        showDeleteAccountPasswordStep()
        compose.onNodeWithTag(SECOND_FACTOR_TITLE_TAG).assertExists()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithTag(SECOND_FACTOR_TITLE_TAG).assertDoesNotExist()
        compose.onNodeWithTag(DELETE_ACCOUNT_PASSWORD_TAG).assertExists()
        deleteAccount.uiState.value.step shouldBe DeleteAccountStep.Password
    }

    @Test
    fun deleteAccountWhenNothingWaitsForACodeTheMessageShowsAndNothingIsDeleted() {
        resolver.answer = TotpAnswer.NotSignedIn
        showDeleteAccountPasswordStep()
        enterCode()
        compose
            .onNodeWithText("Two-step verification was not finished, so the deletion did not go on. Try again.")
            .assertExists()
        deleteAccount.uiState.value.error shouldBe DeleteAccountError.SecondFactorExpired
        deleteAccount.uiState.value.step shouldBe DeleteAccountStep.Password
    }

    @Test
    fun deleteAccountWrongCodeStaysOnTheCodeScreenAndDeletesNothing() {
        resolver.answer = TotpAnswer.WrongCode
        showDeleteAccountPasswordStep()
        enterCode()
        compose.onNodeWithText("That code is not right").assertExists()
        deleteAccount.uiState.value.step shouldBe DeleteAccountStep.Password
        deleteAccount.uiState.value.busy shouldBe false
    }

    /** The self-review's finding: a code accepted after Back must not carry over to the next code step. */
    @Test
    fun anAnswerThatCameAfterBackDoesNotAnswerTheNextCodeStep() {
        val gate = CompletableDeferred<TotpAnswer>()
        val slow = SecondFactorViewModel(SecondFactor(connectivity, SecondFactorResolver { gate.await() }))
        showChangePassword(slow)
        compose.onNodeWithTag(SECOND_FACTOR_CODE_TAG).performTextInput("482193")
        compose.onNodeWithTag(SECOND_FACTOR_VERIFY_TAG).performClick()
        compose.onNodeWithContentDescription("Back").performClick()
        gate.complete(TotpAnswer.Done) // the first attempt's code is accepted, with nobody there to take it
        compose.waitForIdle()
        compose.onNodeWithTag(CHANGE_PASSWORD_BUTTON_TAG).performClick() // a new attempt: it needs its own code
        compose.waitForIdle()
        compose.onNodeWithTag(SECOND_FACTOR_TITLE_TAG).assertExists()
        passwords.passwords shouldBe listOf("old password 1", "old password 1")
        closed shouldBe 0
    }
}
