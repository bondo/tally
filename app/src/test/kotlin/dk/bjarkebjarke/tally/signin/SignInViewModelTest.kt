package dk.bjarkebjarke.tally.signin

import dk.bjarkebjarke.tally.domain.session.Authentication
import dk.bjarkebjarke.tally.domain.session.GoogleCredentials
import dk.bjarkebjarke.tally.domain.session.GoogleIdToken
import dk.bjarkebjarke.tally.domain.session.GoogleSignIn
import dk.bjarkebjarke.tally.domain.session.GoogleSignInResult
import dk.bjarkebjarke.tally.testing.FakeAuthentication
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakeGoogleCredentials
import dk.bjarkebjarke.tally.testing.FakeSessionState
import dk.bjarkebjarke.tally.testing.NothingToClear
import dk.bjarkebjarke.tally.testing.sessionEnds
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

// trace: M1-16 AUTH-01.3 AUTH-01.6 AUTH-01.7
// trace: M1-130 AUTH-10.3
// trace: M2-134 AUTH-09.3
// trace: M2-218.1.2 SYNC-03.1

/** M1-16 (AUTH-01, SYNC-03): what "Continue with Google" leaves on the sign-in screen, with fakes for every outcome. */
@OptIn(ExperimentalCoroutinesApi::class)
class SignInViewModelTest {
    private val connectivity = FakeConnectivity()
    private val credentials = FakeGoogleCredentials()
    private val authentication = FakeAuthentication()

    @Before
    fun mainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetDispatcher() = Dispatchers.resetMain()

    private fun viewModel() =
        SignInViewModel(
            GoogleSignIn(connectivity, credentials, authentication, NothingToClear),
            FakeSessionState(),
            sessionEnds(),
        )

    @Test
    fun startsWithNoMessageAndNothingRunning() {
        viewModel().uiState.value shouldBe SignInUiState()
    }

    @Test
    fun signedInShowsNothingAndSignsInWithThePickedToken() {
        val viewModel = viewModel()
        viewModel.continueWithGoogle()
        viewModel.uiState.value shouldBe SignInUiState(busy = true, signingIn = true)
        authentication.googleIdTokens shouldBe listOf("fake-google-id-token")
    }

    @Test
    fun offlineShowsTheNeedsConnectionMessageAndNeverOpensThePicker() {
        connectivity.online = false
        val viewModel = viewModel()
        viewModel.continueWithGoogle()
        viewModel.uiState.value shouldBe SignInUiState(message = SignInMessage.NeedsConnection)
        credentials.steps shouldBe emptyList()
    }

    /** M2-218.1.2: the line stays until the next try (flow.md section 8). */
    @Test
    fun theNeedsConnectionMessageIsNotSpentByBeingShownAndTheNextTryClearsIt() {
        connectivity.online = false
        val viewModel = viewModel()
        viewModel.continueWithGoogle()
        viewModel.messageShown()
        viewModel.uiState.value shouldBe SignInUiState(message = SignInMessage.NeedsConnection)
        viewModel.continueWithGoogle()
        viewModel.uiState.value shouldBe SignInUiState(message = SignInMessage.NeedsConnection)
        connectivity.online = true
        viewModel.continueWithGoogle()
        viewModel.uiState.value shouldBe SignInUiState(busy = true, signingIn = true)
    }

    @Test
    fun aNeededSecondFactorAsksForTheCodeStepOnceWithNoMessage() {
        authentication.googleResult = GoogleSignInResult.SecondFactorNeeded
        val viewModel = viewModel()
        viewModel.continueWithGoogle()
        viewModel.uiState.value shouldBe SignInUiState(secondFactorNeeded = true)
        viewModel.secondFactorShown()
        viewModel.uiState.value shouldBe SignInUiState()
    }

    @Test
    fun noOtherOutcomeAsksForTheCodeStep() {
        val others =
            listOf(
                GoogleSignInResult.SignedIn,
                GoogleSignInResult.Cancelled,
                GoogleSignInResult.NoAccount,
                GoogleSignInResult.NeedsConnection,
                GoogleSignInResult.EmailHasPasswordAccount,
                GoogleSignInResult.Failed,
            )
        for (result in others) {
            authentication.googleResult = result
            val viewModel = viewModel()
            viewModel.continueWithGoogle()
            viewModel.uiState.value.secondFactorNeeded shouldBe false
        }
    }

    @Test
    fun aClosedPickerShowsNothing() {
        credentials.answer = GoogleIdToken.Cancelled
        val viewModel = viewModel()
        viewModel.continueWithGoogle()
        viewModel.uiState.value shouldBe SignInUiState()
    }

    @Test
    fun noGoogleAccountOnThePhoneShowsTheNoAccountMessage() {
        credentials.answer = GoogleIdToken.NoAccount
        val viewModel = viewModel()
        viewModel.continueWithGoogle()
        viewModel.uiState.value shouldBe SignInUiState(message = SignInMessage.NoAccount)
    }

    @Test
    fun aFailedPickerOrFirebaseShowsTheFailedMessage() {
        credentials.answer = GoogleIdToken.Failed
        val first = viewModel()
        first.continueWithGoogle()
        first.uiState.value shouldBe SignInUiState(message = SignInMessage.Failed)

        authentication.googleResult = GoogleSignInResult.Failed
        credentials.answer = GoogleIdToken.Picked("t")
        val second = viewModel()
        second.continueWithGoogle()
        second.uiState.value shouldBe SignInUiState(message = SignInMessage.Failed)
    }

    /** M1-130: the non-Gmail collision has its own message (OQ-34(a), wireframe 44), not the failed one. */
    @Test
    fun aGoogleAccountWhoseEmailHasAPasswordAccountShowsTheCollisionMessage() {
        authentication.googleResult = GoogleSignInResult.EmailHasPasswordAccount
        val viewModel = viewModel()
        viewModel.continueWithGoogle()
        viewModel.uiState.value shouldBe SignInUiState(message = SignInMessage.EmailHasPasswordAccount)
    }

    @Test
    fun aShownMessageIsCleared() {
        val others =
            listOf(
                GoogleSignInResult.NoAccount,
                GoogleSignInResult.EmailHasPasswordAccount,
                GoogleSignInResult.Failed,
            )
        for (result in others) {
            authentication.googleResult = result
            val viewModel = viewModel()
            viewModel.continueWithGoogle()
            viewModel.uiState.value.message shouldNotBe null
            viewModel.messageShown()
            viewModel.uiState.value shouldBe SignInUiState()
        }
    }

    /** ADR 0005: the view model outlives the screen, so a new opening drops the line it was left with. */
    @Test
    fun openingTheScreenAgainClearsTheNeedsConnectionMessage() {
        connectivity.online = false
        val viewModel = viewModel()
        viewModel.continueWithGoogle()
        viewModel.opened()
        viewModel.uiState.value shouldBe SignInUiState()
    }

    /** An answer that arrived while the screen was away is still told. */
    @Test
    fun openingTheScreenKeepsASnackbarMessageNotYetShown() {
        authentication.googleResult = GoogleSignInResult.Failed
        val viewModel = viewModel()
        viewModel.continueWithGoogle()
        viewModel.opened()
        viewModel.uiState.value shouldBe SignInUiState(message = SignInMessage.Failed)
    }

    @Test
    fun aNewTryClearsTheOldMessage() {
        connectivity.online = false
        val viewModel = viewModel()
        viewModel.continueWithGoogle()
        connectivity.online = true
        viewModel.continueWithGoogle()
        viewModel.uiState.value shouldBe SignInUiState(busy = true, signingIn = true)
    }

    /** R1-02: while the picker is open the screen is busy, a second tap opens no second picker, and busy ends after. */
    @Test
    fun aSecondTapWhileBusyOpensNoSecondPicker() {
        val gate = CompletableDeferred<GoogleIdToken>()
        val picker = GatedCredentials(gate)
        val viewModel =
            SignInViewModel(
                GoogleSignIn(connectivity, picker, authentication, NothingToClear),
                FakeSessionState(),
                sessionEnds(),
            )
        viewModel.continueWithGoogle()
        viewModel.uiState.value shouldBe SignInUiState(busy = true)
        viewModel.continueWithGoogle()
        picker.pickers shouldBe 1
        gate.complete(GoogleIdToken.Picked("t"))
        viewModel.uiState.value shouldBe SignInUiState(busy = true, signingIn = true)
        authentication.googleIdTokens shouldBe listOf("t")
    }

    // trace: M2-367 AUTH-07.5
    @Test
    fun anAnswerAfterTheScreenWasLeftChangesNothing() {
        val gate = CompletableDeferred<GoogleIdToken>()
        val viewModel =
            SignInViewModel(
                GoogleSignIn(connectivity, GatedCredentials(gate), authentication, NothingToClear),
                FakeSessionState(),
                sessionEnds(),
            )
        viewModel.continueWithGoogle()
        viewModel.screenLeft()
        gate.complete(GoogleIdToken.Picked("t"))
        viewModel.uiState.value shouldBe SignInUiState()
    }

    // trace: M2-373 AUTH-07.6
    @Test
    fun signingInStartsWhenTheAccountIsPickedNotWhileThePickerIsOpen() {
        val picked = CompletableDeferred<GoogleIdToken>()
        val firebase = CompletableDeferred<GoogleSignInResult>()
        val viewModel =
            SignInViewModel(
                GoogleSignIn(connectivity, GatedCredentials(picked), GatedAuthentication(firebase), NothingToClear),
                FakeSessionState(),
                sessionEnds(),
            )
        viewModel.continueWithGoogle()
        viewModel.uiState.value shouldBe SignInUiState(busy = true)
        picked.complete(GoogleIdToken.Picked("t"))
        viewModel.uiState.value shouldBe SignInUiState(busy = true, signingIn = true)
        firebase.complete(GoogleSignInResult.SignedIn)
        viewModel.uiState.value shouldBe SignInUiState(busy = true, signingIn = true)
    }

    @Test
    fun signingInEndsWithAnErrorOrTheCodeStep() {
        for (result in listOf(GoogleSignInResult.Failed, GoogleSignInResult.SecondFactorNeeded)) {
            authentication.googleResult = result
            val viewModel = viewModel()
            viewModel.continueWithGoogle()
            viewModel.uiState.value.signingIn shouldBe false
        }
    }

    @Test
    fun aPickAfterTheScreenWasLeftSaysNothing() {
        val picked = CompletableDeferred<GoogleIdToken>()
        val firebase = CompletableDeferred<GoogleSignInResult>()
        val viewModel =
            SignInViewModel(
                GoogleSignIn(connectivity, GatedCredentials(picked), GatedAuthentication(firebase), NothingToClear),
                FakeSessionState(),
                sessionEnds(),
            )
        viewModel.continueWithGoogle()
        viewModel.screenLeft()
        picked.complete(GoogleIdToken.Picked("t"))
        viewModel.uiState.value shouldBe SignInUiState()
    }

    private class GatedAuthentication(
        private val gate: CompletableDeferred<GoogleSignInResult>,
    ) : Authentication {
        override suspend fun signInWithGoogle(idToken: String) = gate.await()

        override fun signOut() = Unit
    }

    private class GatedCredentials(
        private val gate: CompletableDeferred<GoogleIdToken>,
    ) : GoogleCredentials {
        var pickers = 0

        override suspend fun idToken(): GoogleIdToken {
            pickers++
            return gate.await()
        }

        override suspend fun clearCredentialState() = Unit
    }
}
