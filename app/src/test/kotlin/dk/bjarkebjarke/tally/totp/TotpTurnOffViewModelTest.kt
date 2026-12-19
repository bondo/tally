package dk.bjarkebjarke.tally.totp

import dk.bjarkebjarke.tally.domain.account.AccountProfile
import dk.bjarkebjarke.tally.domain.session.TotpAnswer
import dk.bjarkebjarke.tally.domain.session.TotpSecret
import dk.bjarkebjarke.tally.domain.session.TotpSetup
import dk.bjarkebjarke.tally.testing.FakeTotpMultiFactor
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

// trace: M2-49.4 AUTH-09.4 AUTH-09.5

/** M2-49.4 (AUTH-09.4, AUTH-09.5): turning two-step verification off, with a fake [FakeTotpMultiFactor]. */
@OptIn(ExperimentalCoroutinesApi::class)
class TotpTurnOffViewModelTest {
    private val factor =
        FakeTotpMultiFactor(TotpSetup(TotpSecret.parse("JBSWY3DPEHPK3PXP")!!, "ann@example.com"), enrolled = true)

    @Before
    fun mainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetDispatcher() = Dispatchers.resetMain()

    private fun viewModel(hasPassword: Boolean = true) =
        TotpTurnOffViewModel(factor) { AccountProfile("Ann", "ann@example.com", hasPassword) }

    private fun TotpTurnOffViewModel.state() = uiState.value

    @Test
    fun startsUnknownUntilOpened() {
        viewModel().state() shouldBe TotpTurnOffUiState()
        factor.steps shouldBe emptyList()
    }

    @Test
    fun opensOnWhenTheUserHasAFactorAndIsAPasswordAccount() {
        val viewModel = viewModel()
        viewModel.opened()
        viewModel.state() shouldBe TotpTurnOffUiState(offered = true, on = true)
    }

    @Test
    fun opensOffWhenTheUserHasNoFactor() {
        factor.enrolled = false
        val viewModel = viewModel()
        viewModel.opened()
        viewModel.state() shouldBe TotpTurnOffUiState(offered = true, on = false)
    }

    @Test
    fun aGoogleAccountIsNotOfferedAndFirebaseIsNotAsked() {
        val viewModel = viewModel(hasPassword = false)
        viewModel.opened()
        viewModel.state() shouldBe TotpTurnOffUiState(offered = false, on = false)
        viewModel.turnOff()
        factor.steps shouldBe emptyList()
    }

    @Test
    fun turningOffRemovesTheFactorAndSaysSoOnce() {
        val viewModel = viewModel()
        viewModel.opened()
        viewModel.turnOff()
        factor.enrolled shouldBe false
        viewModel.state() shouldBe TotpTurnOffUiState(offered = true, on = false, turnedOff = true)
        viewModel.turnedOffShown()
        viewModel.state() shouldBe TotpTurnOffUiState(offered = true, on = false)
    }

    @Test
    fun eachRefusalKeepsItOnAndShowsItsError() {
        val cases =
            listOf(
                TotpAnswer.RecentLoginRequired to TotpTurnOffError.RecentLoginRequired,
                TotpAnswer.NoConnection to TotpTurnOffError.NeedsConnection,
                TotpAnswer.TooManyAttempts to TotpTurnOffError.TooManyAttempts,
                TotpAnswer.Failed to TotpTurnOffError.Failed,
                TotpAnswer.WrongCode to TotpTurnOffError.Failed,
                TotpAnswer.EnrollmentRefused to TotpTurnOffError.Failed,
            )
        for ((answer, error) in cases) {
            factor.enrolled = true
            factor.unenrollAnswer = answer
            val viewModel = viewModel()
            viewModel.opened()
            viewModel.turnOff()
            factor.enrolled shouldBe true
            viewModel.state() shouldBe TotpTurnOffUiState(offered = true, on = true, error = error)
        }
    }

    @Test
    fun whenNobodyIsSignedInTheUserStartsAgain() {
        factor.unenrollAnswer = TotpAnswer.NotSignedIn
        val viewModel = viewModel()
        viewModel.opened()
        viewModel.turnOff()
        viewModel.state() shouldBe TotpTurnOffUiState(offered = true, on = true, expired = true)
        viewModel.expiredShown()
        viewModel.state() shouldBe TotpTurnOffUiState(offered = true, on = true)
    }

    @Test
    fun anErrorIsClearedByTheNextTry() {
        factor.unenrollAnswer = TotpAnswer.Failed
        val viewModel = viewModel()
        viewModel.opened()
        viewModel.turnOff()
        factor.unenrollAnswer = TotpAnswer.Done
        viewModel.turnOff()
        viewModel.state() shouldBe TotpTurnOffUiState(offered = true, on = false, turnedOff = true)
    }
}
