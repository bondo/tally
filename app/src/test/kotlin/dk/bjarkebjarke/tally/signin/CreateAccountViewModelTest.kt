package dk.bjarkebjarke.tally.signin

import androidx.lifecycle.SavedStateHandle
import dk.bjarkebjarke.tally.domain.NameError
import dk.bjarkebjarke.tally.domain.account.NameSaving
import dk.bjarkebjarke.tally.domain.session.PasswordAccount
import dk.bjarkebjarke.tally.domain.session.PasswordAnswer
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakePasswordAuthentication
import dk.bjarkebjarke.tally.testing.FakeProfileRepository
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

// trace: M1-136 AUTH-05.2 AUTH-05.3 AUTH-05.4 AUTH-05.5 AUTH-05.6 AUTH-05.7 AUTH-10.1 AUTH-12.1

/** M1-136 (AUTH-05, AUTH-10, OQ-26, SYNC-03): what "Create account" leaves on the screen, per fake answer. */
@OptIn(ExperimentalCoroutinesApi::class)
class CreateAccountViewModelTest {
    private val steps = mutableListOf<String>()
    private val connectivity = FakeConnectivity()
    private val authentication = FakePasswordAuthentication(steps = steps)
    private val profiles = FakeProfileRepository(steps)

    @Before
    fun mainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetDispatcher() = Dispatchers.resetMain()

    private fun empty(savedState: SavedStateHandle = SavedStateHandle()) =
        CreateAccountViewModel(
            PasswordAccount(connectivity, authentication, NothingToClear) { 0L },
            profiles,
            FakeSessionState(),
            savedState,
        )

    private fun filled() =
        empty().also {
            it.nameChanged("  Kim Larsen ")
            it.emailChanged(" kim@example.com ")
            it.passwordChanged("twelve chars!")
        }

    @Test
    fun startsEmptyWithTheWordHidden() {
        empty().uiState.value shouldBe CreateAccountUiState()
    }

    @Test
    fun createsWithTheTrimmedEmailSavesTheTrimmedNameThenSendsTheEmail() {
        val viewModel = filled()
        viewModel.createAccount()
        authentication.emails shouldBe listOf("kim@example.com")
        authentication.passwords shouldBe listOf("twelve chars!")
        profiles.saved shouldBe listOf("Kim Larsen")
        steps shouldBe listOf("createUser", "saveName", "useAppLanguage", "sendEmailVerification")
        viewModel.uiState.value.checkYourEmail shouldBe true
        viewModel.uiState.value.busy shouldBe false
    }

    // trace: M2-372.1.1 AUTH-05.3

    @Test // the name step asks for the name later
    fun onAFullPhoneTheAccountIsMadeWithNoNameSaved() {
        profiles.saving = NameSaving.NoRoom
        val viewModel = filled()
        viewModel.createAccount()
        profiles.saved shouldBe emptyList()
        steps shouldBe listOf("createUser", "saveName", "useAppLanguage", "sendEmailVerification")
        viewModel.uiState.value.checkYourEmail shouldBe true
    }

    // trace: M2-372.1.1

    @Test // as for a new account, the name step asks for the name later
    fun onAFullPhoneTheOwnAccountIsSignedInToWithNoNameSaved() {
        authentication.createUserAnswer = PasswordAnswer.EmailInUse
        authentication.signedInEmailVerified = true
        profiles.saving = NameSaving.NoRoom
        filled().createAccount()
        steps shouldBe listOf("createUser", "signIn", "saveNameIfNone")
        profiles.saved shouldBe emptyList()
    }

    // trace: M2-368 AUTH-05.8

    @Test
    fun theOwnAccountsPasswordKeepsTheFormBusyWithNoCheckYourEmailFlag() {
        authentication.createUserAnswer = PasswordAnswer.EmailInUse
        authentication.signedInEmailVerified = true
        val viewModel = filled()
        viewModel.createAccount()
        profiles.saved shouldBe listOf("Kim Larsen")
        steps shouldBe listOf("createUser", "signIn", "saveNameIfNone")
        viewModel.uiState.value.busy shouldBe true
        viewModel.uiState.value.checkYourEmail shouldBe false
        viewModel.uiState.value.name shouldBe "  Kim Larsen "
    }

    @Test
    fun aSavedNameIsNotWrittenOverByTheTypedOne() {
        authentication.createUserAnswer = PasswordAnswer.EmailInUse
        profiles.name.value = "Kim"
        filled().createAccount()
        profiles.saved shouldBe emptyList()
    }

    @Test
    fun anAccountWithTwoStepVerificationAsksForTheCodeStepOnce() {
        authentication.createUserAnswer = PasswordAnswer.EmailInUse
        authentication.signInAnswer = PasswordAnswer.SecondFactorRequired
        val viewModel = filled()
        viewModel.createAccount()
        profiles.saved shouldBe emptyList()
        viewModel.uiState.value shouldBe
            CreateAccountUiState(name = "  Kim Larsen ", email = " kim@example.com ", secondFactorNeeded = true)
        viewModel.secondFactorShown()
        viewModel.uiState.value.secondFactorNeeded shouldBe false
    }

    @Test
    fun anEmptyOrBlankNameShowsAFieldErrorAndCreatesNothing() {
        for (name in listOf("", "   ", "  ")) {
            val viewModel = filled()
            viewModel.nameChanged(name)
            viewModel.createAccount()
            viewModel.uiState.value.nameError shouldBe NameError.Empty
        }
        steps shouldBe emptyList()
    }

    @Test
    fun aNameOver50CodePointsShowsAFieldErrorAndCreatesNothing() {
        val viewModel = filled()
        viewModel.nameChanged("a".repeat(51))
        viewModel.createAccount()
        viewModel.uiState.value.nameError shouldBe NameError.TooLong
        steps shouldBe emptyList()
    }

    @Test
    fun aShortPasswordShowsAFieldErrorAndCreatesNothing() {
        val viewModel = filled()
        viewModel.passwordChanged("eleven char")
        viewModel.createAccount()
        viewModel.uiState.value.passwordTooShort shouldBe true
        steps shouldBe emptyList()
    }

    @Test
    fun anEmailThatIsEmptyShowsAFieldErrorAndCreatesNothing() {
        val viewModel = filled()
        viewModel.emailChanged("  ")
        viewModel.createAccount()
        viewModel.uiState.value.emailInvalid shouldBe true
        steps shouldBe emptyList()
    }

    @Test
    fun anEmailFirebaseRefusesShowsTheEmailFieldError() {
        authentication.createUserAnswer = PasswordAnswer.InvalidEmail
        val viewModel = filled()
        viewModel.createAccount()
        viewModel.uiState.value.emailInvalid shouldBe true
        viewModel.uiState.value.checkYourEmail shouldBe false
        profiles.saved shouldBe emptyList()
    }

    @Test
    fun anEmailThatHasAnAccountEndsLikeANewOneWithNoNameSaved() {
        authentication.createUserAnswer = PasswordAnswer.EmailInUse
        authentication.signInAnswer = PasswordAnswer.Refused // another password than the account's
        val viewModel = filled()
        viewModel.createAccount()
        viewModel.uiState.value.checkYourEmail shouldBe true
        viewModel.uiState.value.error shouldBe null
        profiles.saved shouldBe emptyList()
        steps shouldBe listOf("createUser", "signIn")
    }

    @Test
    fun otherAnswersShowTheirOneError() {
        val expected =
            mapOf(
                PasswordAnswer.TooManyAttempts to CreateAccountError.TooManyAttempts,
                PasswordAnswer.NoConnection to CreateAccountError.NeedsConnection,
                PasswordAnswer.Failed to CreateAccountError.Failed,
            )
        for ((answer, error) in expected) {
            authentication.createUserAnswer = answer
            val viewModel = filled()
            viewModel.createAccount()
            viewModel.uiState.value.error shouldBe error
            viewModel.uiState.value.busy shouldBe false
        }
    }

    @Test
    fun offlineNeedsAConnectionAndAsksNothing() {
        connectivity.online = false
        val viewModel = filled()
        viewModel.createAccount()
        viewModel.uiState.value.error shouldBe CreateAccountError.NeedsConnection
        steps shouldBe emptyList()
    }

    @Test
    fun editingAFieldClearsItsErrorAndTheOneError() {
        connectivity.online = false
        val viewModel = filled()
        viewModel.nameChanged("")
        viewModel.createAccount()
        viewModel.nameChanged("Kim")
        viewModel.uiState.value.nameError shouldBe null
        viewModel.passwordChanged("short")
        viewModel.createAccount()
        viewModel.passwordChanged("twelve chars!")
        viewModel.uiState.value.passwordTooShort shouldBe false
        viewModel.createAccount()
        viewModel.uiState.value.error shouldBe CreateAccountError.NeedsConnection
        viewModel.emailChanged("kim@example.com")
        viewModel.uiState.value.error shouldBe null
    }

    // trace: M2-218.1.1
    @Test
    fun editingTheNameClearsTheOneErrorSoTheUserCanTryAgain() {
        authentication.createUserAnswer = PasswordAnswer.TooManyAttempts
        val viewModel = filled()
        viewModel.createAccount()
        viewModel.uiState.value.error shouldBe CreateAccountError.TooManyAttempts
        viewModel.nameChanged("Kim")
        viewModel.uiState.value.error shouldBe null
    }

    @Test
    fun theShowButtonTogglesTheWordAndKeepsWhatWasTyped() {
        val viewModel = filled()
        viewModel.togglePasswordVisible()
        viewModel.uiState.value.passwordVisible shouldBe true
        viewModel.uiState.value.password shouldBe "twelve chars!"
        viewModel.togglePasswordVisible()
        viewModel.uiState.value.passwordVisible shouldBe false
    }

    @Test
    fun aSecondTapWhileBusySendsNothingMore() {
        val dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
        val viewModel = filled()
        viewModel.createAccount()
        viewModel.uiState.value.busy shouldBe true
        viewModel.createAccount()
        dispatcher.scheduler.advanceUntilIdle()
        authentication.emails shouldBe listOf("kim@example.com")
        viewModel.uiState.value.busy shouldBe false
    }

    @Test
    fun aCreatedAccountEmptiesTheFormAndLeavesOnlyTheCheckYourEmailFlag() {
        val viewModel = filled()
        viewModel.togglePasswordVisible()
        viewModel.createAccount()
        viewModel.uiState.value shouldBe CreateAccountUiState(checkYourEmail = true, checkedEmail = "kim@example.com")
    }

    @Test
    fun anEmailThatHasAnAccountEmptiesTheFormToo() {
        authentication.createUserAnswer = PasswordAnswer.EmailInUse
        val viewModel = filled()
        viewModel.createAccount()
        viewModel.uiState.value shouldBe CreateAccountUiState(checkYourEmail = true, checkedEmail = "kim@example.com")
    }

    @Test
    fun aFailedCreateKeepsWhatWasTyped() {
        authentication.createUserAnswer = PasswordAnswer.Failed
        val viewModel = filled()
        viewModel.createAccount()
        viewModel.uiState.value.name shouldBe "  Kim Larsen "
        viewModel.uiState.value.email shouldBe " kim@example.com "
        viewModel.uiState.value.password shouldBe "twelve chars!"
    }

    @Test
    fun theCheckYourEmailScreenGetsTheTrimmedEmailAndNothingElseOfTheForm() {
        val viewModel = filled()
        viewModel.createAccount()
        viewModel.uiState.value shouldBe CreateAccountUiState(checkYourEmail = true, checkedEmail = "kim@example.com")
    }

    @Test
    fun anEmailThatHasAnAccountGetsTheSameStateAndNobodyIsSignedIn() {
        authentication.createUserAnswer = PasswordAnswer.EmailInUse
        authentication.signInAnswer = PasswordAnswer.Refused // another password than the account's
        val viewModel = filled()
        viewModel.createAccount()
        viewModel.uiState.value shouldBe CreateAccountUiState(checkYourEmail = true, checkedEmail = "kim@example.com")
        profiles.saved shouldBe emptyList()
    }

    @Test
    fun theCheckYourEmailScreenNamesTheSubmittedAddressNotAFieldEditedMeanwhile() {
        val dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
        val viewModel = filled()
        viewModel.createAccount()
        viewModel.emailChanged("alex@example.com")
        dispatcher.scheduler.advanceUntilIdle()
        authentication.emails shouldBe listOf("kim@example.com")
        viewModel.uiState.value.checkedEmail shouldBe "kim@example.com"
    }

    @Test
    fun theCheckYourEmailScreenNamesTheAddressInLowerCaseAsFirebaseKeepsIt() {
        val viewModel = filled()
        viewModel.emailChanged(" Kim@Example.COM ")
        viewModel.createAccount()
        viewModel.uiState.value.checkedEmail shouldBe "kim@example.com"
    }

    @Test
    fun aNewViewModelStartsWithoutTheCheckYourEmailScreenAsAColdStartDoes() {
        val savedState = SavedStateHandle()
        filledOn(savedState).createAccount()
        empty(savedState).uiState.value.checkYourEmail shouldBe false
    }

    /** #1031: Sign out while the sign-up's last step is in flight must not leave the flag for the next sign-up. */
    @Test
    fun aSignUpAnsweringAfterSignOutLeavesNoCheckYourEmailFlagAndAnEmptyForm() {
        val dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
        val viewModel = filled()
        viewModel.createAccount()
        viewModel.checkYourEmailShown() // Sign out, before the sign-up answered
        dispatcher.scheduler.advanceUntilIdle()
        viewModel.uiState.value shouldBe CreateAccountUiState()
    }

    /** R1-01: a Create account tapped after Sign out is not ignored for the first sign-up and ends on the screen. */
    @Test
    fun aCreateAccountTappedAfterSignOutWhileTheFirstIsBusyStillEndsOnCheckYourEmail() {
        val dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
        val viewModel = filled()
        viewModel.createAccount()
        viewModel.checkYourEmailShown()
        viewModel.nameChanged("Kim")
        viewModel.emailChanged("kim@example.com")
        viewModel.passwordChanged("twelve chars!")
        viewModel.createAccount()
        dispatcher.scheduler.advanceUntilIdle()
        viewModel.uiState.value shouldBe CreateAccountUiState(checkYourEmail = true, checkedEmail = "kim@example.com")
        authentication.emails shouldBe listOf("kim@example.com", "kim@example.com")
    }

    /** R1-01: the stale answer landing while the next form is typed wipes nothing. */
    @Test
    fun aStaleAnswerKeepsWhatWasTypedAfterSignOut() {
        val dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
        val viewModel = filled()
        viewModel.createAccount()
        viewModel.checkYourEmailShown()
        viewModel.emailChanged("alex@example.com")
        dispatcher.scheduler.advanceUntilIdle()
        viewModel.uiState.value.email shouldBe "alex@example.com"
        viewModel.uiState.value.checkYourEmail shouldBe false
    }

    @Test
    fun aSignUpStartedAfterSignOutStillShowsCheckYourEmail() {
        val dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
        val viewModel = filled()
        viewModel.createAccount()
        viewModel.checkYourEmailShown()
        dispatcher.scheduler.advanceUntilIdle()
        viewModel.nameChanged("Kim")
        viewModel.emailChanged("kim@example.com")
        viewModel.passwordChanged("twelve chars!")
        viewModel.createAccount()
        dispatcher.scheduler.advanceUntilIdle()
        viewModel.uiState.value shouldBe CreateAccountUiState(checkYourEmail = true, checkedEmail = "kim@example.com")
    }

    @Test
    fun showingTheCheckYourEmailScreenConsumesTheFlag() {
        val viewModel = filled()
        viewModel.createAccount()
        viewModel.checkYourEmailShown()
        viewModel.uiState.value shouldBe CreateAccountUiState()
    }

    @Test
    fun theTypedNameAndEmailSurviveANewViewModelOnTheSameSavedState() {
        val savedState = SavedStateHandle()
        filledOn(savedState)
        val restored = empty(savedState)
        restored.uiState.value.name shouldBe "  Kim Larsen "
        restored.uiState.value.email shouldBe " kim@example.com "
    }

    @Test
    fun thePasswordIsNeverKeptInTheSavedState() {
        val savedState = SavedStateHandle()
        filledOn(savedState)
        empty(savedState).uiState.value.password shouldBe ""
        savedState.keys().none { savedState.get<Any>(it) == "twelve chars!" } shouldBe true
    }

    @Test
    fun aCreatedAccountLeavesNothingInTheSavedState() {
        val savedState = SavedStateHandle()
        filledOn(savedState).createAccount()
        empty(savedState).uiState.value shouldBe CreateAccountUiState()
    }

    private fun filledOn(savedState: SavedStateHandle) =
        empty(savedState).also {
            it.nameChanged("  Kim Larsen ")
            it.emailChanged(" kim@example.com ")
            it.passwordChanged("twelve chars!")
        }
}
