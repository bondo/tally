package dk.bjarkebjarke.tally.secondfactor

import dk.bjarkebjarke.tally.domain.session.SecondFactor
import dk.bjarkebjarke.tally.domain.session.SecondFactorResolver
import dk.bjarkebjarke.tally.domain.session.TotpAnswer
import dk.bjarkebjarke.tally.domain.session.TotpCode
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakeSecondFactorResolver
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

// trace: M2-49.3.3 AUTH-09.3 AUTH-04.4

/** M2-49.3.3 (AUTH-09.3, SYNC-03): what "Verify" leaves on wireframe 31, with a fake resolver for each answer. */
@OptIn(ExperimentalCoroutinesApi::class)
class SecondFactorViewModelTest {
    private val connectivity = FakeConnectivity()
    private val resolver = FakeSecondFactorResolver()

    @Before
    fun mainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetDispatcher() = Dispatchers.resetMain()

    private fun viewModel(
        code: String = CODE,
        resolver: SecondFactorResolver = this.resolver,
    ) = SecondFactorViewModel(SecondFactor(connectivity, resolver)).also { it.codeChanged(code) }

    private fun SecondFactorViewModel.state() = uiState.value

    @Test
    fun startsEmpty() {
        SecondFactorViewModel(SecondFactor(connectivity, resolver)).state() shouldBe SecondFactorUiState()
    }

    @Test
    fun anAcceptedCodeEmptiesTheFieldAndSaysSo() {
        val viewModel = viewModel()
        viewModel.verify()
        resolver.codes shouldBe listOf(CODE)
        viewModel.state() shouldBe SecondFactorUiState(done = true)
    }

    @Test
    fun theDoneFlagIsSpentOnceShown() {
        val viewModel = viewModel()
        viewModel.verify()
        viewModel.doneShown()
        viewModel.state() shouldBe SecondFactorUiState()
    }

    @Test
    fun aWrongCodeIsAFieldErrorAndKeepsTheCode() {
        resolver.answer = TotpAnswer.WrongCode
        val viewModel = viewModel()
        viewModel.verify()
        viewModel.state() shouldBe SecondFactorUiState(code = CODE, codeWrong = true)
    }

    @Test
    fun anythingButSixDigitsIsAFieldErrorAndAsksNothing() {
        for (text in listOf("", "12345", "1234567", "12345a", "abcdef", "١٢٣٤٥٦")) {
            val viewModel = viewModel(code = text)
            viewModel.verify()
            viewModel.state() shouldBe SecondFactorUiState(code = text, codeWrong = true)
        }
        resolver.codes shouldBe emptyList()
    }

    @Test
    fun editingTheCodeClearsItsErrors() {
        resolver.answer = TotpAnswer.WrongCode
        val viewModel = viewModel()
        viewModel.verify()
        viewModel.codeChanged("12345")
        viewModel.state() shouldBe SecondFactorUiState(code = "12345")
        resolver.answer = TotpAnswer.TooManyAttempts
        viewModel.codeChanged(CODE)
        viewModel.verify()
        viewModel.codeChanged(OTHER)
        viewModel.state() shouldBe SecondFactorUiState(code = OTHER)
    }

    @Test
    fun tooManyAttemptsIsTheTryAgainLaterMessageNotAFieldError() {
        resolver.answer = TotpAnswer.TooManyAttempts
        val viewModel = viewModel()
        viewModel.verify()
        viewModel.state() shouldBe SecondFactorUiState(code = CODE, error = SecondFactorError.TooManyAttempts)
    }

    @Test
    fun offlineNeedsAConnectionAndAsksNothing() {
        connectivity.online = false
        val viewModel = viewModel()
        viewModel.verify()
        resolver.codes shouldBe emptyList()
        viewModel.state() shouldBe SecondFactorUiState(code = CODE, error = SecondFactorError.NeedsConnection)
    }

    @Test
    fun eachOtherAnswerShowsItsErrorUnderTheField() {
        val cases =
            listOf(
                TotpAnswer.NoConnection to SecondFactorError.NeedsConnection,
                TotpAnswer.RecentLoginRequired to SecondFactorError.Failed,
                TotpAnswer.Failed to SecondFactorError.Failed,
            )
        for ((answer, error) in cases) {
            resolver.answer = answer
            val viewModel = viewModel()
            viewModel.verify()
            viewModel.state() shouldBe SecondFactorUiState(code = CODE, error = error)
        }
    }

    @Test
    fun whenNothingWaitsForACodeTheUserStartsAgain() {
        resolver.answer = TotpAnswer.NotSignedIn
        val viewModel = viewModel()
        viewModel.verify()
        viewModel.state() shouldBe SecondFactorUiState(expired = true)
        viewModel.expiredShown()
        viewModel.state() shouldBe SecondFactorUiState()
    }

    @Test
    fun oneCheckRunsAtATimeAndEditingDuringItGivesNoFieldError() {
        val gate = CompletableDeferred<TotpAnswer>()
        val waiting = SecondFactorResolver { gate.await() }
        val viewModel = viewModel(resolver = waiting)
        viewModel.verify()
        viewModel.state().busy shouldBe true
        viewModel.verify()
        viewModel.codeChanged(OTHER)
        gate.complete(TotpAnswer.WrongCode)
        viewModel.state() shouldBe SecondFactorUiState(code = OTHER)
    }

    @Test
    fun resetEmptiesWhatAnEarlierStepLeftBehind() {
        val accepted = viewModel()
        accepted.verify()
        accepted.reset()
        accepted.state() shouldBe SecondFactorUiState()
        val expired = viewModel(resolver = FakeSecondFactorResolver(TotpAnswer.NotSignedIn))
        expired.verify()
        expired.reset()
        expired.state() shouldBe SecondFactorUiState()
    }

    @Test
    fun resetEndsACheckThatStillRunsSoItsAnswerIsNotKept() {
        val gate = CompletableDeferred<TotpAnswer>()
        val viewModel = viewModel(resolver = SecondFactorResolver { gate.await() })
        viewModel.verify()
        viewModel.reset()
        gate.complete(TotpAnswer.Done)
        viewModel.state() shouldBe SecondFactorUiState()
    }

    private companion object {
        const val CODE = "123456"
        const val OTHER = "654321"
    }
}
