package dk.bjarkebjarke.tally.totp

import dk.bjarkebjarke.tally.domain.account.AccountProfile
import dk.bjarkebjarke.tally.domain.session.TotpAnswer
import dk.bjarkebjarke.tally.domain.session.TotpCode
import dk.bjarkebjarke.tally.domain.session.TotpMultiFactor
import dk.bjarkebjarke.tally.domain.session.TotpSecret
import dk.bjarkebjarke.tally.domain.session.TotpSetup
import dk.bjarkebjarke.tally.domain.session.TotpStart
import dk.bjarkebjarke.tally.testing.FakeSessionState
import dk.bjarkebjarke.tally.testing.FakeTotpMultiFactor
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

// trace: M2-49.4.1 AUTH-09.1 AUTH-09.2 AUTH-09.5
// trace: M2-49.5.5 AUTH-09.5
// trace: M2-168 AUTH-09.7 AUTH-09.9
// trace: M2-180.6

/** M2-49.4.1 (AUTH-09.1, AUTH-09.2, AUTH-09.5): wireframes 29 and 30 over a fake [FakeTotpMultiFactor]. */
@OptIn(ExperimentalCoroutinesApi::class)
class TotpEnrolViewModelTest {
    private val setup = TotpSetup(TotpSecret.parse("JBSWY3DPEHPK3PXP")!!, "ann@example.com")
    private val factor = FakeTotpMultiFactor(setup)

    @Before
    fun mainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetDispatcher() = Dispatchers.resetMain()

    /** [inner] whose start and finish wait for their gate, so a call can be seen while it runs. */
    private class Gated(
        private val inner: TotpMultiFactor,
        private val startGate: CompletableDeferred<Unit>,
        private val finishGate: CompletableDeferred<Unit>,
    ) : TotpMultiFactor by inner {
        override suspend fun startEnrollment(): TotpStart = startGate.await().let { inner.startEnrollment() }

        override suspend fun finishEnrollment(code: TotpCode): TotpAnswer =
            finishGate.await().let { inner.finishEnrollment(code) }
    }

    private val startGate = CompletableDeferred<Unit>()
    private val finishGate = CompletableDeferred<Unit>()

    private fun viewModel(
        hasPassword: Boolean = true,
        gated: Boolean = false,
    ) = TotpEnrolViewModel(
        if (gated) Gated(factor, startGate, finishGate) else factor,
        TotpKeyNote(),
        FakeSessionState(),
    ) {
        AccountProfile("Ann", "ann@example.com", hasPassword)
    }

    /** On the setup step with the code typed; the next finish waits for [finishGate]. */
    private fun onSetupWithCode(): TotpEnrolViewModel {
        startGate.complete(Unit)
        val viewModel = viewModel(gated = true)
        viewModel.continueFromWarning()
        viewModel.codeChanged(CODE)
        return viewModel
    }

    private fun TotpEnrolViewModel.state() = uiState.value

    @Test
    fun startsOnTheWarningAndAsksFirebaseNothing() {
        viewModel().state() shouldBe TotpEnrolUiState()
        factor.steps shouldBe emptyList()
    }

    /** R1-01: the view model outlives a sign-in in the activity; opening reads the account signed in now. */
    @Test
    fun anAccountThatSignedInAfterTheViewModelWasBuiltIsOfferedOnOpening() {
        var profile = AccountProfile(null, null)
        val viewModel = TotpEnrolViewModel(factor, TotpKeyNote(), FakeSessionState()) { profile }
        viewModel.state().offered shouldBe false
        profile = AccountProfile("Ann", "ann@example.com", hasPassword = true)
        viewModel.opened()
        viewModel.state() shouldBe TotpEnrolUiState()
        viewModel.continueFromWarning()
        factor.steps.isEmpty() shouldBe false
    }

    @Test
    fun aGoogleAccountThatSignedInAfterAPasswordOneIsNotOfferedOnOpening() {
        var profile = AccountProfile("Ann", "ann@example.com", hasPassword = true)
        val viewModel = TotpEnrolViewModel(factor, TotpKeyNote(), FakeSessionState()) { profile }
        profile = AccountProfile("Ann", "ann@gmail.com", hasPassword = false)
        viewModel.opened()
        viewModel.state().offered shouldBe false
        viewModel.continueFromWarning()
        factor.steps shouldBe emptyList()
    }

    @Test
    fun anAnswerAfterASignOutByTheSessionIsDropped() {
        val session = FakeSessionState(signedIn = true)
        val viewModel =
            TotpEnrolViewModel(Gated(factor, startGate, finishGate), TotpKeyNote(), session) {
                AccountProfile("Ann", "ann@example.com", hasPassword = true)
            }
        startGate.complete(Unit)
        viewModel.continueFromWarning()
        viewModel.codeChanged(CODE)
        viewModel.turnOn()
        session.signedIn = false
        viewModel.state() shouldBe TotpEnrolUiState()
        finishGate.complete(Unit)
        viewModel.state() shouldBe TotpEnrolUiState()
    }

    @Test
    fun aKeyThatArrivesAfterASignOutByTheSessionIsDropped() {
        val session = FakeSessionState(signedIn = true)
        val viewModel =
            TotpEnrolViewModel(Gated(factor, startGate, finishGate), TotpKeyNote(), session) {
                AccountProfile("Ann", "ann@example.com", hasPassword = true)
            }
        viewModel.continueFromWarning()
        session.signedIn = false
        startGate.complete(Unit)
        viewModel.state() shouldBe TotpEnrolUiState()
    }

    /** The key of one account answers after the next one signed in: the note stays the first one's. */
    @Test
    fun aKeyThatArrivesAfterAnotherSignedInIsNotNotedForThem() {
        val session = FakeSessionState(signedIn = true)
        val note = TotpKeyNote()
        var profile = AccountProfile("Ann", "ann@example.com", hasPassword = true)
        val viewModel = TotpEnrolViewModel(Gated(factor, startGate, finishGate), note, session) { profile }
        viewModel.continueFromWarning()
        session.signedIn = false
        profile = AccountProfile("Ben", "ben@example.com", hasPassword = true)
        session.signedIn = true
        startGate.complete(Unit)
        note.account shouldBe "ann@example.com"
    }

    @Test
    fun aGoogleAccountIsNotOffered() {
        val viewModel = viewModel(hasPassword = false)
        viewModel.state() shouldBe TotpEnrolUiState(offered = false)
        viewModel.continueFromWarning()
        factor.steps shouldBe emptyList()
        viewModel.state() shouldBe TotpEnrolUiState(offered = false)
    }

    @Test
    fun continuingShowsTheKeyAndTheUriWithoutTurningItOn() {
        val viewModel = viewModel()
        viewModel.continueFromWarning()
        viewModel.state() shouldBe
            TotpEnrolUiState(step = TotpEnrolStep.Setup, uri = setup.otpauthUri(), key = "JBSW Y3DP EHPK 3PXP")
        factor.enrolled shouldBe false
    }

    @Test
    fun cancellingTheWarningSaysSoAndIsSpentOnce() {
        val viewModel = viewModel()
        viewModel.cancelled()
        viewModel.state() shouldBe TotpEnrolUiState(closed = true)
        viewModel.closedShown()
        viewModel.state() shouldBe TotpEnrolUiState()
        factor.steps shouldBe emptyList()
    }

    @Test
    fun aCorrectCodeTurnsItOnAndSaysSo() {
        val viewModel = viewModel()
        viewModel.continueFromWarning()
        viewModel.codeChanged("482 100")
        viewModel.turnOn()
        factor.codes shouldBe listOf("482100")
        factor.enrolled shouldBe true
        viewModel.state() shouldBe TotpEnrolUiState(done = true)
        viewModel.doneShown()
        viewModel.state() shouldBe TotpEnrolUiState()
    }

    @Test
    fun aWrongCodeIsAFieldErrorAndKeepsTheKey() {
        factor.finishAnswer = TotpAnswer.WrongCode
        val viewModel = viewModel()
        viewModel.continueFromWarning()
        viewModel.codeChanged(CODE)
        viewModel.turnOn()
        factor.enrolled shouldBe false
        viewModel.state() shouldBe setupState(code = CODE, codeWrong = true)
    }

    @Test
    fun anythingButSixDigitsIsAFieldErrorAndAsksNothing() {
        for (text in listOf("", "12345", "1234567", "12345a", "١٢٣٤٥٦")) {
            val viewModel = viewModel()
            viewModel.continueFromWarning()
            viewModel.codeChanged(text)
            viewModel.turnOn()
            viewModel.state() shouldBe setupState(code = text, codeWrong = true)
        }
        factor.steps.count { it == "finishEnrollment" } shouldBe 0
    }

    @Test
    fun editingTheCodeClearsItsErrors() {
        factor.finishAnswer = TotpAnswer.TooManyAttempts
        val viewModel = viewModel()
        viewModel.continueFromWarning()
        viewModel.codeChanged(CODE)
        viewModel.turnOn()
        viewModel.state().error shouldBe TotpEnrolError.TooManyAttempts
        viewModel.codeChanged("12345")
        viewModel.state() shouldBe setupState(code = "12345")
    }

    @Test
    fun eachStartAnswerShowsItsErrorOnTheWarning() {
        val cases =
            listOf(
                TotpAnswer.EnrollmentRefused to TotpEnrolError.EnrollmentRefused,
                TotpAnswer.RecentLoginRequired to TotpEnrolError.RecentLoginRequired,
                TotpAnswer.NoConnection to TotpEnrolError.NeedsConnection,
                TotpAnswer.TooManyAttempts to TotpEnrolError.TooManyAttempts,
                TotpAnswer.Failed to TotpEnrolError.Failed,
            )
        for ((answer, error) in cases) {
            factor.startAnswer = answer
            val viewModel = viewModel()
            viewModel.continueFromWarning()
            viewModel.state() shouldBe TotpEnrolUiState(error = error)
        }
    }

    @Test
    fun eachFinishAnswerShowsItsErrorUnderTheField() {
        val cases =
            listOf(
                TotpAnswer.NoConnection to TotpEnrolError.NeedsConnection,
                TotpAnswer.RecentLoginRequired to TotpEnrolError.RecentLoginRequired,
                TotpAnswer.EnrollmentRefused to TotpEnrolError.EnrollmentRefused,
                TotpAnswer.Failed to TotpEnrolError.Failed,
            )
        for ((answer, error) in cases) {
            factor.finishAnswer = answer
            val viewModel = viewModel()
            viewModel.continueFromWarning()
            viewModel.codeChanged(CODE)
            viewModel.turnOn()
            viewModel.state() shouldBe setupState(code = CODE, error = error)
        }
    }

    @Test
    fun whenNobodyIsSignedInTheUserStartsAgain() {
        factor.startAnswer = TotpAnswer.NotSignedIn
        val viewModel = viewModel()
        viewModel.continueFromWarning()
        viewModel.state() shouldBe TotpEnrolUiState(expired = true)
        viewModel.expiredShown()
        viewModel.state() shouldBe TotpEnrolUiState()
    }

    @Test
    fun leavingTheScreenForgetsTheKeyAndTheCode() {
        val viewModel = viewModel()
        viewModel.continueFromWarning()
        viewModel.codeChanged(CODE)
        viewModel.closed()
        viewModel.state() shouldBe TotpEnrolUiState()
    }

    @Test
    fun whileTheKeyIsAskedForTheScreenIsBusyAndASecondTapAsksNothing() {
        val viewModel = viewModel(gated = true)
        viewModel.continueFromWarning()
        viewModel.state() shouldBe TotpEnrolUiState(busy = true)
        viewModel.continueFromWarning()
        startGate.complete(Unit)
        factor.steps shouldBe listOf("startEnrollment")
        viewModel.state().busy shouldBe false
    }

    @Test
    fun whileTheCodeIsSentTheScreenIsBusyAndASecondTapAsksNothing() {
        val viewModel = onSetupWithCode()
        viewModel.turnOn()
        viewModel.state() shouldBe setupState(code = CODE).copy(busy = true)
        viewModel.turnOn()
        finishGate.complete(Unit)
        factor.steps.count { it == "finishEnrollment" } shouldBe 1
        viewModel.state() shouldBe TotpEnrolUiState(done = true)
    }

    @Test
    fun leavingTheScreenWhileACallRunsKeepsTheState() {
        val viewModel = onSetupWithCode()
        viewModel.turnOn()
        viewModel.closed()
        viewModel.state() shouldBe setupState(code = CODE).copy(busy = true)
        finishGate.complete(Unit)
        viewModel.state() shouldBe TotpEnrolUiState(done = true)
    }

    @Test
    fun editingTheCodeWhileItIsRefusedLeavesTheFieldWithoutAnError() {
        factor.finishAnswer = TotpAnswer.WrongCode
        val viewModel = onSetupWithCode()
        viewModel.turnOn()
        viewModel.codeChanged("654321")
        finishGate.complete(Unit)
        viewModel.state() shouldBe setupState(code = "654321")
    }

    private var account = AccountProfile("Ann", "ann@example.com", hasPassword = true)

    private fun restorable(note: TotpKeyNote = TotpKeyNote()) =
        TotpEnrolViewModel(factor, note, FakeSessionState()) {
            account
        }

    /** What Android gives back after it closed the app: the saved account, and nothing else. */
    private fun TotpKeyNote.afterProcessDeath() = TotpKeyNote().also { it.restore(account) }

    @Test
    fun theFirstKeyIsNotCalledAStartOver() {
        val viewModel = restorable()
        viewModel.continueFromWarning()
        viewModel.state().startedOver shouldBe false
    }

    @Test
    fun aNewKeyAfterAndroidClosedTheAppSaysSetupStartedOver() {
        val note = TotpKeyNote()
        restorable(note).continueFromWarning()
        val restored = restorable(note.afterProcessDeath())
        restored.state() shouldBe TotpEnrolUiState()
        restored.continueFromWarning()
        restored.state().startedOver shouldBe true
    }

    @Test
    fun aNewKeyAfterLeavingTheScreenSaysSetupStartedOver() {
        val viewModel = restorable()
        viewModel.continueFromWarning()
        viewModel.closed()
        viewModel.continueFromWarning()
        viewModel.state().startedOver shouldBe true
    }

    @Test
    fun aStartThatGaveNoKeyIsNotCountedAsOne() {
        factor.startAnswer = TotpAnswer.NoConnection
        val viewModel = restorable()
        viewModel.continueFromWarning()
        factor.startAnswer = TotpAnswer.Done
        viewModel.continueFromWarning()
        viewModel.state().startedOver shouldBe false
    }

    @Test
    fun anotherAccountIsNotToldThatSetupStartedOver() {
        val viewModel = restorable()
        viewModel.continueFromWarning()
        account = AccountProfile("Bo", "bo@example.com", hasPassword = true)
        viewModel.closed()
        viewModel.continueFromWarning()
        viewModel.state().startedOver shouldBe false
    }

    @Test
    fun aFinishedSetupForgetsThatAKeyWasGiven() {
        val viewModel = restorable()
        viewModel.continueFromWarning()
        viewModel.codeChanged(CODE)
        viewModel.turnOn()
        viewModel.closed()
        viewModel.continueFromWarning()
        viewModel.state().startedOver shouldBe false
    }

    @Test
    fun whatIsNotedForTheSavedStateIsOnlyTheAccount() {
        val note = TotpKeyNote()
        restorable(note).continueFromWarning()
        note.account shouldBe "ann@example.com"
    }

    /** A bundle from before this process gave a key or finished is stale. */
    @Test
    fun anOlderSavedAccountDoesNotReplaceWhatThisProcessDid() {
        val note = TotpKeyNote()
        note.finished()
        note.restore("ann@example.com")
        note.account shouldBe null
    }

    /** A bundle that arrives after this process gave a key is older than that key. */
    @Test
    fun anOlderSavedAccountDoesNotReplaceAKeyThisProcessGave() {
        val note = TotpKeyNote()
        note.keyGivenTo("bo@example.com")
        note.restore("ann@example.com")
        note.account shouldBe "bo@example.com"
    }

    @Test
    fun noAppFoundIsSaidUntilAnAppOpens() {
        val viewModel = restorable()
        viewModel.continueFromWarning()
        viewModel.appOpened(found = false)
        viewModel.state() shouldBe setupState().copy(noApp = true)
        viewModel.appOpened(found = true)
        viewModel.state() shouldBe setupState()
    }

    private fun setupState(
        code: String = "",
        codeWrong: Boolean = false,
        error: TotpEnrolError? = null,
    ) = TotpEnrolUiState(
        step = TotpEnrolStep.Setup,
        uri = setup.otpauthUri(),
        key = "JBSW Y3DP EHPK 3PXP",
        code = code,
        codeWrong = codeWrong,
        error = error,
    )

    private companion object {
        const val CODE = "123456"
    }
}
