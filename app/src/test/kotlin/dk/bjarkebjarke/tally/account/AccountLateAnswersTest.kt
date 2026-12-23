package dk.bjarkebjarke.tally.account

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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
import dk.bjarkebjarke.tally.domain.account.DeleteAccount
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
import dk.bjarkebjarke.tally.totp.TOTP_TURN_ON_TAG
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

// trace: M2-180.6

/** M2-180.6 (#863, ADR 0005): an answer that comes after Back opens no old dialog at the next visit and is not lost. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en")
class AccountLateAnswersTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val connectivity = FakeConnectivity()
    private val profile = AccountProfile("Sam Jensen", "sam@example.com", hasPassword = true)

    /** Completed by the test: the answer it holds back comes then. */
    private val check = CompletableDeferred<Unit>()
    private val pendingWrites = CompletableDeferred<Unit>()
    private val turnOn = CompletableDeferred<Unit>()

    private val session = FakeSessionState(signedIn = true)
    private val userData = FakeLocalUserData()
    private val slowUserData =
        object : LocalUserData by userData {
            override suspend fun awaitPendingWrites(): Boolean {
                pendingWrites.await()
                return false // not all sent: the answer is the question
            }
        }
    private val account =
        AccountViewModel(
            FakeAccountProfiles(profile),
            FakeCrashReports(),
            SignOut(
                connectivity,
                slowUserData,
                FakeAuthentication(),
                FakeGoogleCredentials(),
                CoroutineScope(SupervisorJob()),
            ),
            idleDeleteAccount(connectivity),
            FakeSessionState(),
        )
    private val deletion: DeleteAccount = idleDeleteAccount(connectivity, IdleServer(hold = check))
    private val deleteAccount = DeleteAccountViewModel(deletion, FakeAccountProfiles(profile), FakeSessionState())
    private val factor =
        FakeTotpMultiFactor(TotpSetup(TotpSecret.parse("JBSWY3DPEHPK3PXP")!!, "sam@example.com"))
    private val slowFactor =
        object : TotpMultiFactor by factor {
            override suspend fun finishEnrollment(code: TotpCode): TotpAnswer {
                turnOn.await()
                return factor.finishEnrollment(code)
            }
        }
    private val screens =
        AccountScreens(
            account,
            ProfileModels(
                YourNameViewModel(FakeProfileRepository(), connectivity, SavedStateHandle()),
                HouseholdRowViewModel(householdMember(), FakeHouseholdDetails()),
            ),
            deleteAccount,
            idleExportViewModel(connectivity),
            ChangePasswordViewModel(
                PasswordAccount(connectivity, FakePasswordAuthentication(), NothingToClear) { 0L },
            ),
            TwoStepModels(
                TotpEnrolViewModel(slowFactor, TotpKeyNote(), session) { profile },
                TotpTurnOffViewModel(factor) { profile },
                SecondFactorViewModel(SecondFactor(connectivity, FakeSecondFactorResolver())),
            ),
        )

    private fun openAccount() {
        compose.setContent {
            TallyAppNoOps(
                StartUiState.Ready(StartStep.Home),
                account = { onBack, onChangePassword, onTurnOnTwoStep, onHousehold ->
                    screens.Account(onBack, onChangePassword, onTurnOnTwoStep, onHousehold)
                },
                totpEnrol = { onClose -> screens.TotpEnrol(onClose) },
                avatarInitial = { "S" },
            )
        }
        visitAccount()
    }

    private fun visitAccount() {
        compose.onNodeWithContentDescription("Account").performClick()
        compose.waitForIdle()
    }

    private fun back() {
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitForIdle()
    }

    private fun tap(text: String) {
        compose.onNodeWithText(text).performScrollTo().performClick()
        compose.waitForIdle()
    }

    private fun answer(gate: CompletableDeferred<Unit>) {
        compose.runOnUiThread { gate.complete(Unit) }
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
    fun aDeleteAccountCheckAnsweredOnTheScreenOpensItsDialog() {
        openAccount()
        tap("Delete account")
        answer(check)
        compose.onNodeWithTag(DELETE_ACCOUNT_DIALOG_TAG).assertExists()
    }

    @Test
    fun aSignOutQuestionAnsweredAfterBackIsNotAskedAtTheNextVisit() {
        openAccount()
        tap("Sign out")
        back()
        answer(pendingWrites)
        visitAccount()
        compose.onNodeWithTag(SIGN_OUT_QUESTION_TAG).assertDoesNotExist()
        account.uiState.value.signingOut shouldBe false
    }

    @Test
    fun aSignOutQuestionAnsweredOnTheScreenIsAsked() {
        openAccount()
        tap("Sign out")
        answer(pendingWrites)
        compose.onNodeWithTag(SIGN_OUT_QUESTION_TAG).assertExists()
    }

    private fun sendCode() {
        tap("Turn on two-step verification")
        compose.onNodeWithText("Continue").performClick()
        compose.onNodeWithTag(TOTP_CODE_TAG).performTextInput("123456")
        compose.onNodeWithTag(TOTP_TURN_ON_TAG).performScrollTo().performClick()
        compose.waitForIdle()
    }

    @Test
    fun aTurnOnAnsweredAfterBackIsToldOnAccountAndTheRowReadsTurnOff() {
        openAccount()
        sendCode()
        back()
        answer(turnOn)
        compose.onNodeWithText("Two-step verification is on").assertExists()
        compose.onNodeWithText("Turn off two-step verification").assertExists()
        compose.onNodeWithText("Turn on two-step verification").assertDoesNotExist()
    }

    @Test
    fun aTurnOnAnsweredAwayFromAccountIsToldAtTheNextVisit() {
        openAccount()
        sendCode()
        back()
        back()
        answer(turnOn)
        visitAccount()
        compose.onNodeWithText("Two-step verification is on").assertExists()
        compose.onNodeWithText("Turn off two-step verification").assertExists()
    }

    @Test
    fun aTurnOnAnsweredAfterASignOutIsNotToldToTheNextAccount() {
        openAccount()
        sendCode()
        back()
        back()
        compose.runOnUiThread { session.signedIn = false }
        compose.waitForIdle()
        compose.runOnUiThread { session.signedIn = true }
        answer(turnOn)
        visitAccount()
        compose.onNodeWithText("Two-step verification is on").assertDoesNotExist()
    }

    /** A rotation is not leaving Account: what answered, or is about to, still shows. */
    @Test
    fun aConfigurationChangeDropsNoCheck() {
        var shown by mutableStateOf(true)
        compose.setContent {
            if (shown) screens.Account({}, {}, {}, {}, changingConfigurations = { true })
        }
        tap("Delete account")
        shown = false
        compose.waitForIdle()
        answer(check)
        shown = true
        compose.waitForIdle()
        compose.onNodeWithTag(DELETE_ACCOUNT_DIALOG_TAG).assertExists()
    }

    @Test
    fun aRefusedTurnOnAnsweredAfterBackIsNotToldAsOn() {
        factor.finishAnswer = TotpAnswer.WrongCode
        openAccount()
        sendCode()
        back()
        answer(turnOn)
        compose.onNodeWithText("Two-step verification is on").assertDoesNotExist()
        compose.onNodeWithText("Turn on two-step verification").assertExists()
    }
}
