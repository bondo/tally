package dk.bjarkebjarke.tally.signin

import androidx.lifecycle.SavedStateHandle
import dk.bjarkebjarke.tally.domain.session.PasswordAccount
import dk.bjarkebjarke.tally.domain.session.PasswordAnswer
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakePasswordAuthentication
import dk.bjarkebjarke.tally.testing.FakeSessionState
import dk.bjarkebjarke.tally.testing.NothingToClear
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

// trace: M1-135 AUTH-08.1 AUTH-10.2

/** M1-135 (AUTH-08, AUTH-10, SYNC-03): what "Send link" leaves on the reset screen, with a fake for each answer. */
@OptIn(ExperimentalCoroutinesApi::class)
class ResetPasswordViewModelTest {
    private val connectivity = FakeConnectivity()
    private val authentication = FakePasswordAuthentication()

    @Before
    fun mainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetDispatcher() = Dispatchers.resetMain()

    private fun viewModel(email: String = " sam@example.com ") =
        ResetPasswordViewModel(
            PasswordAccount(connectivity, authentication, NothingToClear) {
                0L
            },
            FakeSessionState(),
            SavedStateHandle(),
        ).also { it.emailChanged(email) }

    @Test
    fun startsEmpty() {
        ResetPasswordViewModel(
            PasswordAccount(connectivity, authentication, NothingToClear) { 0L },
            FakeSessionState(),
            SavedStateHandle(),
        ).uiState.value shouldBe
            ResetPasswordUiState()
    }

    @Test
    fun sendsToTheTrimmedEmailAndShowsTheLinkSentMessage() {
        val viewModel = viewModel()
        viewModel.sendLink()
        authentication.emails shouldBe listOf("sam@example.com")
        viewModel.uiState.value.sent shouldBe true
        viewModel.uiState.value.error shouldBe null
        viewModel.uiState.value.busy shouldBe false
    }

    @Test
    fun anEmailWithoutAnAccountShowsTheSameMessage() {
        authentication.resetAnswer = PasswordAnswer.Refused
        val viewModel = viewModel()
        viewModel.sendLink()
        viewModel.uiState.value.sent shouldBe true
        viewModel.uiState.value.error shouldBe null
    }

    @Test
    fun anEmptyOrBlankEmailShowsTheInvalidEmailErrorAndAsksNothing() {
        for (email in listOf("", "   ")) {
            val viewModel = viewModel(email)
            viewModel.sendLink()
            viewModel.uiState.value.error shouldBe ResetPasswordError.InvalidEmail
            viewModel.uiState.value.sent shouldBe false
        }
        authentication.emails shouldBe emptyList()
    }

    @Test
    fun theServerRejectingTheAddressShowsTheInvalidEmailError() {
        authentication.resetAnswer = PasswordAnswer.InvalidEmail
        val viewModel = viewModel()
        viewModel.sendLink()
        viewModel.uiState.value.error shouldBe ResetPasswordError.InvalidEmail
        viewModel.uiState.value.sent shouldBe false
    }

    @Test
    fun tooManyAttemptsShowsItsOwnError() {
        authentication.resetAnswer = PasswordAnswer.TooManyAttempts
        val viewModel = viewModel()
        viewModel.sendLink()
        viewModel.uiState.value.error shouldBe ResetPasswordError.TooManyAttempts
        viewModel.uiState.value.sent shouldBe false
    }

    @Test
    fun offlineNeedsAConnectionAndAsksNothing() {
        connectivity.online = false
        val viewModel = viewModel()
        viewModel.sendLink()
        viewModel.uiState.value.error shouldBe ResetPasswordError.NeedsConnection
        viewModel.uiState.value.sent shouldBe false
        authentication.emails shouldBe emptyList()
    }

    @Test
    fun anyOtherFailureShowsTheFailedError() {
        authentication.resetAnswer = PasswordAnswer.Failed
        val viewModel = viewModel()
        viewModel.sendLink()
        viewModel.uiState.value.error shouldBe ResetPasswordError.Failed
        viewModel.uiState.value.sent shouldBe false
    }

    @Test
    fun editingTheEmailClearsTheErrorAndTheSentMessage() {
        authentication.resetAnswer = PasswordAnswer.TooManyAttempts
        val viewModel = viewModel()
        viewModel.sendLink()
        viewModel.emailChanged("kim@example.com")
        viewModel.uiState.value.error shouldBe null
        authentication.resetAnswer = PasswordAnswer.Done
        viewModel.sendLink()
        viewModel.uiState.value.sent shouldBe true
        viewModel.emailChanged("lee@example.com")
        viewModel.uiState.value.sent shouldBe false
    }

    @Test
    fun aSecondTapWhileBusySendsNothingMore() {
        val dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
        val viewModel = viewModel()
        viewModel.sendLink()
        viewModel.uiState.value.busy shouldBe true
        viewModel.sendLink()
        dispatcher.scheduler.advanceUntilIdle()
        authentication.emails shouldBe listOf("sam@example.com")
        viewModel.uiState.value.busy shouldBe false
    }

    @Test
    fun anEmailEditedWhileSendingNeverShowsTheSentMessageForTheNewAddress() {
        val dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
        val viewModel = viewModel(" sam@exmple.com ")
        viewModel.sendLink()
        viewModel.emailChanged("sam@example.com")
        dispatcher.scheduler.advanceUntilIdle()
        authentication.emails shouldBe listOf("sam@exmple.com")
        viewModel.uiState.value.email shouldBe "sam@example.com"
        viewModel.uiState.value.sent shouldBe false
        viewModel.uiState.value.error shouldBe null
        viewModel.uiState.value.busy shouldBe false
    }

    @Test
    fun anErrorForTheOldAddressIsNotShownForAnEmailEditedWhileSending() {
        authentication.resetAnswer = PasswordAnswer.TooManyAttempts
        val dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
        val viewModel = viewModel(" sam@exmple.com ")
        viewModel.sendLink()
        viewModel.emailChanged("sam@example.com")
        dispatcher.scheduler.advanceUntilIdle()
        viewModel.uiState.value.error shouldBe null
        viewModel.uiState.value.busy shouldBe false
    }
}
