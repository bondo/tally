package dk.bjarkebjarke.tally.signin

import dk.bjarkebjarke.tally.domain.account.AccountProfile
import dk.bjarkebjarke.tally.domain.session.PasswordAccount
import dk.bjarkebjarke.tally.domain.session.PasswordAnswer
import dk.bjarkebjarke.tally.domain.session.SignOut
import dk.bjarkebjarke.tally.testing.FakeAccountProfiles
import dk.bjarkebjarke.tally.testing.FakeAuthentication
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakeGoogleCredentials
import dk.bjarkebjarke.tally.testing.FakeLocalUserData
import dk.bjarkebjarke.tally.testing.FakePasswordAuthentication
import dk.bjarkebjarke.tally.testing.NothingToClear
import dk.bjarkebjarke.tally.testing.sessionEnds
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

// trace: M1-17 AUTH-06.2 AUTH-06.4 AUTH-06.5 AUTH-10.1
// trace: M2-373.1 AUTH-06.9

/** M1-17 (AUTH-06, AUTH-10, SYNC-03): what Continue, Send again and Sign out leave on the check your email screen. */
@OptIn(ExperimentalCoroutinesApi::class)
class VerifyEmailViewModelTest {
    private val steps = mutableListOf<String>()
    private val connectivity = FakeConnectivity()
    private val passwords = FakePasswordAuthentication(steps = steps)
    private val authentication = FakeAuthentication(steps = steps)
    private val userData = FakeLocalUserData(steps = steps)
    private var now = 0L

    @Before
    fun mainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetDispatcher() = Dispatchers.resetMain()

    private val profiles = FakeAccountProfiles(AccountProfile("Kim", "kim@example.com"))

    private fun viewModel(account: PasswordAccount = PasswordAccount(connectivity, passwords, NothingToClear) { now }) =
        VerifyEmailViewModel(
            account,
            SignOut(
                connectivity,
                userData,
                authentication,
                FakeGoogleCredentials(steps = steps),
                CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher()),
            ),
            profiles,
            sessionEnds(),
        )

    @Test
    fun showsTheSignedInEmailAndNoMessage() {
        viewModel().uiState.value shouldBe VerifyEmailUiState(email = "kim@example.com")
    }

    @Test
    fun anEmailThatCouldNotBeSentShowsUntilSendAgainWorks() {
        passwords.verificationAnswer = PasswordAnswer.NoConnection
        val account = PasswordAccount(connectivity, passwords, NothingToClear) { now }
        val viewModel = viewModel(account)
        viewModel.uiState.value.emailUnsent shouldBe false
        // The gate shows the screen while the sign-up's email is still being asked for.
        runBlocking { account.createAccount("Kim@Example.com", "twelve chars!") {} }
        viewModel.uiState.value.emailUnsent shouldBe true
        viewModel.opened()
        viewModel.uiState.value.emailUnsent shouldBe true
        viewModel(account).uiState.value.emailUnsent shouldBe true
        passwords.verificationAnswer = PasswordAnswer.Done
        viewModel.sendAgain()
        viewModel.uiState.value.emailUnsent shouldBe false
    }

    @Test
    fun onlyTheAddressWhoseEmailFailedSaysSo() {
        val state = VerifyEmailUiState(email = "kim@example.com", unsentTo = "kim@example.com")
        state.emailUnsent shouldBe true
        state.copy(email = "Kim@Example.com").emailUnsent shouldBe true
        state.copy(email = "alex@example.com").emailUnsent shouldBe false
        state.copy(email = null).emailUnsent shouldBe false
        state.copy(unsentTo = null).emailUnsent shouldBe false
    }

    @Test
    fun openingReadsTheAccountSignedInNow() {
        val viewModel = viewModel()
        profiles.profile = AccountProfile("Alex", "alex@example.com")
        viewModel.opened()
        viewModel.uiState.value.email shouldBe "alex@example.com"
    }

    @Test
    fun continueWithTheLinkOpenedLeavesNoMessage() {
        val viewModel = viewModel()
        viewModel.checkVerified()
        steps shouldBe listOf("reloadEmailVerified")
        viewModel.uiState.value shouldBe VerifyEmailUiState(email = "kim@example.com")
    }

    @Test
    fun continueBeforeTheLinkIsOpenedSaysNotVerifiedYet() {
        passwords.reloadAnswer = PasswordAnswer.NotVerified
        val viewModel = viewModel()
        viewModel.checkVerified()
        viewModel.uiState.value.message shouldBe VerifyEmailMessage.NotVerifiedYet
    }

    @Test
    fun continueWithNobodySignedInSaysTheSameNotVerifiedYet() {
        passwords.reloadAnswer = PasswordAnswer.NotSignedIn
        val viewModel = viewModel()
        viewModel.checkVerified()
        viewModel.uiState.value.message shouldBe VerifyEmailMessage.NotVerifiedYet
    }

    @Test
    fun continueOfflineSaysNeedsConnectionAndAsksNothing() {
        connectivity.online = false
        val viewModel = viewModel()
        viewModel.checkVerified()
        steps shouldBe emptyList()
        viewModel.uiState.value.message shouldBe VerifyEmailMessage.NeedsConnection
    }

    @Test
    fun aFailedContinueSaysFailed() {
        passwords.reloadAnswer = PasswordAnswer.Failed
        val viewModel = viewModel()
        viewModel.checkVerified()
        viewModel.uiState.value.message shouldBe VerifyEmailMessage.Failed
    }

    @Test
    fun sendAgainSendsTheEmailAndSaysSo() {
        val viewModel = viewModel()
        viewModel.sendAgain()
        steps shouldBe listOf("useAppLanguage", "sendEmailVerification")
        viewModel.uiState.value.message shouldBe VerifyEmailMessage.SentAgain
    }

    @Test
    fun sendAgainWithNobodySignedInSaysTheSameSentAgain() {
        passwords.verificationAnswer = PasswordAnswer.NotSignedIn
        val viewModel = viewModel()
        viewModel.sendAgain()
        viewModel.uiState.value.message shouldBe VerifyEmailMessage.SentAgain
    }

    @Test
    fun sendAgainTooSoonSaysTryAgainLaterWithoutAskingFirebase() {
        val viewModel = viewModel()
        viewModel.sendAgain()
        steps.clear()
        now = 1_000
        viewModel.sendAgain()
        steps shouldBe emptyList()
        viewModel.uiState.value.message shouldBe VerifyEmailMessage.TryAgainLater
    }

    @Test
    fun sendAgainOfflineSaysNeedsConnection() {
        connectivity.online = false
        val viewModel = viewModel()
        viewModel.sendAgain()
        viewModel.uiState.value.message shouldBe VerifyEmailMessage.NeedsConnection
    }

    @Test
    fun theMessageIsSpentOnceShown() {
        passwords.reloadAnswer = PasswordAnswer.NotVerified
        val viewModel = viewModel()
        viewModel.checkVerified()
        viewModel.messageShown()
        viewModel.uiState.value.message shouldBe null
    }

    @Test
    fun signOutRunsTheSignOutSteps() {
        viewModel().signOut()
        steps shouldBe listOf("awaitPendingWrites", "clear", "cleared", "signOut", "clearCredentialState")
    }

    @Test
    fun signOutWithUnsentChangesSignsOutAnyway() {
        userData.waitFails = true
        viewModel().signOut()
        steps.takeLast(3) shouldBe listOf("cleared", "signOut", "clearCredentialState")
    }

    @Test
    fun aFailedSignOutSaysFailed() {
        userData.clearFails = true
        val viewModel = viewModel()
        viewModel.signOut()
        viewModel.uiState.value.message shouldBe VerifyEmailMessage.Failed
        viewModel.uiState.value.busy shouldBe false
    }

    @Test
    fun continueWhenFirebaseSaysTooManyAsksSaysTryAgainLater() {
        passwords.reloadAnswer = PasswordAnswer.TooManyAttempts
        val viewModel = viewModel()
        viewModel.checkVerified()
        viewModel.uiState.value.message shouldBe VerifyEmailMessage.TryAgainLater
    }

    @Test
    fun aFailedSendAgainSaysFailed() {
        passwords.verificationAnswer = PasswordAnswer.Failed
        val viewModel = viewModel()
        viewModel.sendAgain()
        viewModel.uiState.value.message shouldBe VerifyEmailMessage.Failed
    }

    @Test
    fun aSecondTapWhileBusyAsksFirebaseOnce() {
        val dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
        val viewModel = viewModel()
        viewModel.checkVerified()
        viewModel.checkVerified()
        viewModel.sendAgain()
        dispatcher.scheduler.advanceUntilIdle()
        steps shouldBe listOf("reloadEmailVerified")
    }
}
