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

// trace: M2-367 AUTH-07.5
// trace: M1-134 AUTH-07.1 AUTH-07.2 AUTH-07.3 AUTH-07.4 AUTH-10.2

/** M1-134 (AUTH-07, OQ-34(c), SYNC-03): what "Sign in" leaves on the email screen, with a fake for each answer. */
@OptIn(ExperimentalCoroutinesApi::class)
class EmailSignInViewModelTest {
    private val connectivity = FakeConnectivity()
    private val authentication = FakePasswordAuthentication()

    @Before
    fun mainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetDispatcher() = Dispatchers.resetMain()

    private fun viewModel() =
        EmailSignInViewModel(
            PasswordAccount(connectivity, authentication, NothingToClear) {
                0L
            },
            FakeSessionState(),
            SavedStateHandle(),
        ).also {
            it.emailChanged(" sam@example.com ")
            it.passwordChanged("hunter2")
        }

    @Test
    fun startsEmptyWithTheWordsHidden() {
        EmailSignInViewModel(
            PasswordAccount(connectivity, authentication, NothingToClear) { 0L },
            FakeSessionState(),
            SavedStateHandle(),
        ).uiState.value shouldBe
            EmailSignInUiState()
    }

    @Test
    fun signsInWithTheTrimmedEmailAndShowsNothing() {
        val viewModel = viewModel()
        viewModel.signIn()
        authentication.emails shouldBe listOf("sam@example.com")
        authentication.passwords shouldBe listOf("hunter2")
        viewModel.uiState.value.error shouldBe null
        viewModel.uiState.value.busy shouldBe true
    }

    @Test
    fun aRightPasswordWithTwoStepVerificationAsksForTheCodeOnceAndShowsNoError() {
        authentication.signInAnswer = PasswordAnswer.SecondFactorRequired
        val viewModel = viewModel()

        viewModel.signIn()

        viewModel.uiState.value.secondFactorNeeded shouldBe true
        viewModel.uiState.value.error shouldBe null
        viewModel.uiState.value.busy shouldBe false
        viewModel.secondFactorShown()
        viewModel.uiState.value.secondFactorNeeded shouldBe false
    }

    @Test
    fun everyRefusedSignInShowsTheSameWrongEmailOrPasswordError() {
        for (answer in listOf(PasswordAnswer.Refused, PasswordAnswer.InvalidEmail, PasswordAnswer.Failed)) {
            authentication.signInAnswer = answer
            val viewModel = viewModel()
            viewModel.signIn()
            viewModel.uiState.value.error shouldBe EmailSignInError.WrongEmailOrPassword
        }
    }

    @Test
    fun emptyFieldsShowTheSameErrorAndAskNothing() {
        val viewModel = viewModel()
        viewModel.passwordChanged("")
        viewModel.signIn()
        viewModel.uiState.value.error shouldBe EmailSignInError.WrongEmailOrPassword
        authentication.emails shouldBe emptyList()
    }

    @Test
    fun aCopyAFailedClearLeftFailsTheSignInWithoutAskingFirebase() {
        val viewModel =
            EmailSignInViewModel(
                PasswordAccount(connectivity, authentication, {
                    false
                }) { 0L },
                FakeSessionState(),
                SavedStateHandle(),
            )
        viewModel.emailChanged("sam@example.com")
        viewModel.passwordChanged("hunter2")
        viewModel.signIn()
        viewModel.uiState.value.error shouldBe EmailSignInError.Failed
        authentication.emails shouldBe emptyList()
    }

    @Test
    fun tooManyAttemptsShowsItsOwnError() {
        authentication.signInAnswer = PasswordAnswer.TooManyAttempts
        val viewModel = viewModel()
        viewModel.signIn()
        viewModel.uiState.value.error shouldBe EmailSignInError.TooManyAttempts
    }

    @Test
    fun offlineNeedsAConnectionAndAsksNothing() {
        connectivity.online = false
        val viewModel = viewModel()
        viewModel.signIn()
        viewModel.uiState.value.error shouldBe EmailSignInError.NeedsConnection
        authentication.emails shouldBe emptyList()
    }

    @Test
    fun editingEitherFieldClearsTheError() {
        authentication.signInAnswer = PasswordAnswer.Refused
        val viewModel = viewModel()
        viewModel.signIn()
        viewModel.emailChanged("kim@example.com")
        viewModel.uiState.value.error shouldBe null
        viewModel.signIn()
        viewModel.passwordChanged("another one")
        viewModel.uiState.value.error shouldBe null
    }

    @Test
    fun theShowButtonTogglesTheWordAndKeepsWhatWasTyped() {
        val viewModel = viewModel()
        viewModel.togglePasswordVisible()
        viewModel.uiState.value.passwordVisible shouldBe true
        viewModel.uiState.value.password shouldBe "hunter2"
        viewModel.togglePasswordVisible()
        viewModel.uiState.value.passwordVisible shouldBe false
    }

    @Test
    fun aSecondTapWhileBusySendsNothingMore() {
        val dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
        val viewModel = viewModel()
        viewModel.signIn()
        viewModel.uiState.value.busy shouldBe true
        viewModel.signIn()
        dispatcher.scheduler.advanceUntilIdle()
        authentication.emails shouldBe listOf("sam@example.com")
        viewModel.uiState.value.busy shouldBe true
    }

    // trace: M2-314 AUTH-09.3
    @Test
    fun aCodeStepThatEndedIsSaidThroughOneOpeningAndGoesWhenAFieldIsEdited() {
        val viewModel = viewModel()
        viewModel.codeStepEnded()
        viewModel.opened()
        viewModel.uiState.value.error shouldBe EmailSignInError.CodeStepEnded
        viewModel.opened()
        viewModel.uiState.value.error shouldBe null
        viewModel.codeStepEnded()
        viewModel.passwordChanged("hunter2")
        viewModel.uiState.value.error shouldBe null
    }

    @Test
    fun aSuccessfulSignInKeepsTheFormBusyUntilItIsLeft() {
        val viewModel = viewModel()
        viewModel.signIn()
        viewModel.uiState.value shouldBe
            EmailSignInUiState(email = " sam@example.com ", password = "hunter2", busy = true)
        viewModel.screenLeft()
        viewModel.uiState.value shouldBe EmailSignInUiState()
    }

    /** M2-367: an answer for a form that was left meanwhile changes nothing, so its button is not left off. */
    @Test
    fun anAnswerAfterTheFormWasLeftChangesNothing() {
        val dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
        val viewModel = viewModel()
        viewModel.signIn()
        viewModel.screenLeft()
        dispatcher.scheduler.advanceUntilIdle()
        viewModel.uiState.value shouldBe EmailSignInUiState()
    }

    /** M2-367: a form that was left starts afresh, also after a code step that ended and was not seen. */
    @Test
    fun aCodeStepThatEndedIsNotSaidOnAFormThatWasLeft() {
        val viewModel = viewModel()
        viewModel.codeStepEnded()
        viewModel.screenLeft()
        viewModel.opened()
        viewModel.uiState.value shouldBe EmailSignInUiState()
    }

    @Test
    fun aFailedSignInKeepsWhatWasTyped() {
        authentication.signInAnswer = PasswordAnswer.Refused
        val viewModel = viewModel()
        viewModel.togglePasswordVisible()
        viewModel.signIn()
        viewModel.uiState.value.email shouldBe " sam@example.com "
        viewModel.uiState.value.password shouldBe "hunter2"
        viewModel.uiState.value.passwordVisible shouldBe true
    }
}
