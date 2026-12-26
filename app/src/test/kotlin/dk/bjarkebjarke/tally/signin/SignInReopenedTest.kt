package dk.bjarkebjarke.tally.signin

import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.NameError
import dk.bjarkebjarke.tally.domain.session.PasswordAccount
import dk.bjarkebjarke.tally.domain.session.PasswordAnswer
import dk.bjarkebjarke.tally.domain.session.PasswordAuthentication
import dk.bjarkebjarke.tally.drawnText
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakePasswordAuthentication
import dk.bjarkebjarke.tally.testing.FakeProfileRepository
import dk.bjarkebjarke.tally.testing.FakeSessionState
import dk.bjarkebjarke.tally.testing.NothingToClear
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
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

// trace: M2-180.2

/**
 * M2-180.2 (#863, ADR 0005): the view models of the email sign-in, create account and reset password screens live as
 * long as the activity, so a screen that is opened again drops the errors and passwords it was left with. The typed
 * email and a sent reset link stay (M2-141), and a configuration change is not an opening.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en")
class SignInReopenedTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val restoration = StateRestorationTester(compose)
    private val session = FakeSessionState(signedIn = false)
    private val authentication = FakePasswordAuthentication()
    private var signUpGate: CompletableDeferred<Unit>? = null
    private val gated =
        object : PasswordAuthentication by authentication {
            override suspend fun createUser(
                email: String,
                password: String,
            ): PasswordAnswer {
                signUpGate?.await()
                return authentication.createUser(email, password)
            }
        }
    private val account = PasswordAccount(FakeConnectivity(), gated, NothingToClear) { 0L }

    private val savedCreate = SavedStateHandle()
    private val signIn by lazy { EmailSignInViewModel(account, session, SavedStateHandle()) }
    private val create by lazy {
        CreateAccountViewModel(account, FakeProfileRepository(mutableListOf()), session, savedCreate)
    }
    private val reset by lazy { ResetPasswordViewModel(account, session, SavedStateHandle()) }

    @Before
    fun mainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetDispatcher() = Dispatchers.resetMain()

    private fun showEmail() {
        restoration.setContent {
            TallyTheme(false) {
                val created by create.uiState.collectAsStateWithLifecycle()
                SignInFlow(
                    signIn = { onEmail -> Text("Sign in screen", Modifier.clickable(onClick = onEmail)) },
                    emailSignIn = { onBack, onCreate, onForgot ->
                        EmailSignInRoute(signIn, EmailSignInActions(onBack, onForgot, onCreate))
                    },
                    createAccount = { onBack -> CreateAccountRoute(create, onBack) },
                    resetPassword = { onBack -> ResetPasswordRoute(reset, onBack) },
                    checkYourEmail = created.checkYourEmail,
                )
            }
        }
        openEmail()
    }

    private fun kept() = savedCreate.keys().mapNotNull { savedCreate.get<String>(it) }

    private fun text(id: Int) = compose.activity.getString(id)

    private fun open(link: SemanticsNodeInteraction) {
        link.performClick()
        compose.waitForIdle()
    }

    private fun openEmail() = open(compose.onNodeWithText("Sign in screen"))

    private fun openCreate() = open(compose.onNodeWithText(text(R.string.email_signin_create)))

    private fun openReset() = open(compose.onNodeWithText(text(R.string.email_signin_forgot)))

    private fun back() {
        compose.onNodeWithContentDescription(text(R.string.account_back)).performClick()
        compose.waitForIdle()
    }

    private fun act(action: () -> Unit) {
        compose.runOnIdle(action)
        compose.waitForIdle()
    }

    private fun refusedSignIn() =
        act {
            authentication.signInAnswer = PasswordAnswer.Refused
            signIn.emailChanged("sam@example.com")
            signIn.passwordChanged("wrong password")
            signIn.togglePasswordVisible()
            signIn.signIn()
        }

    private fun signUp() =
        act {
            create.nameChanged("Sam")
            create.emailChanged("sam@example.com")
            create.passwordChanged("twelve chars!")
            create.createAccount()
        }

    private fun refusedSignUp() {
        act {
            authentication.createUserAnswer = PasswordAnswer.Failed
            create.togglePasswordVisible()
        }
        signUp()
    }

    private fun failedReset() =
        act {
            authentication.resetAnswer = PasswordAnswer.TooManyAttempts
            reset.emailChanged("sam@example.com")
            reset.sendLink()
        }

    @Test
    fun theEmailScreenOpenedAgainHasNoPasswordOrErrorAndKeepsTheEmail() {
        showEmail()
        refusedSignIn()
        compose.onNodeWithTag(PASSWORD_FIELD_TAG).drawnText() shouldBe "wrong password"
        back()
        openEmail()
        signIn.uiState.value shouldBe EmailSignInUiState(email = "sam@example.com")
        // M2-127.2.1: the field holds its own text, which must go with the view model's.
        compose.onNodeWithTag(PASSWORD_FIELD_TAG).drawnText() shouldBe ""
    }

    @Test
    fun theCreateScreenOpenedAgainShowsNoPassword() {
        showEmail()
        openCreate()
        refusedSignUp()
        compose.onNodeWithTag(CREATE_ACCOUNT_PASSWORD_TAG).drawnText() shouldBe "twelve chars!"
        back()
        openCreate()
        compose.onNodeWithTag(CREATE_ACCOUNT_PASSWORD_TAG).drawnText() shouldBe ""
    }

    @Test
    fun theEmailScreenReachedAgainByBackFromResetHasNoPasswordOrError() {
        showEmail()
        refusedSignIn()
        openReset()
        back()
        signIn.uiState.value shouldBe EmailSignInUiState(email = "sam@example.com")
    }

    @Test
    fun theEmailScreenReachedAgainByBackFromCreateHasNoPasswordOrError() {
        showEmail()
        openCreate()
        back()
        restoration.emulateSavedInstanceStateRestore() // the count of screens opened over this one is saved (R3-01)
        refusedSignIn()
        openCreate()
        back()
        signIn.uiState.value shouldBe EmailSignInUiState(email = "sam@example.com")
    }

    @Test
    fun theCreateScreenOpenedAgainIsEmptyButForTheEmail() {
        showEmail()
        openCreate()
        refusedSignUp()
        back()
        openCreate()
        create.uiState.value shouldBe CreateAccountUiState(email = "sam@example.com")
        kept() shouldBe listOf("sam@example.com") // what a process death would bring back
    }

    @Test
    fun theCreateScreenOpenedAgainHasNoFieldErrors() {
        showEmail()
        openCreate()
        act { create.createAccount() }
        create.uiState.value.nameError shouldBe NameError.Empty
        back()
        openCreate()
        create.uiState.value shouldBe CreateAccountUiState()
    }

    @Test
    fun theResetScreenOpenedAgainHasNoErrorAndKeepsTheEmail() {
        showEmail()
        openReset()
        failedReset()
        back()
        openReset()
        reset.uiState.value shouldBe ResetPasswordUiState(email = "sam@example.com")
    }

    @Test
    fun aSentResetLinkIsStillThereWhenTheScreenIsOpenedAgain() {
        showEmail()
        openReset()
        act {
            reset.emailChanged("sam@example.com")
            reset.sendLink()
        }
        back()
        openReset()
        reset.uiState.value shouldBe ResetPasswordUiState(email = "sam@example.com", sent = true)
    }

    // trace: M2-367.1 AUTH-08.5

    /** M2-367.1: opening Reset password again carries the same email, which is not an edit. */
    @Test
    fun theSameEmailCarriedAgainKeepsTheSentMessage() {
        showEmail()
        openReset()
        act {
            reset.emailChanged("sam@example.com")
            reset.sendLink()
        }
        back()
        openReset()
        act { reset.carried("sam@example.com") }
        reset.uiState.value shouldBe ResetPasswordUiState(email = "sam@example.com", sent = true)
    }

    @Test
    fun aRecreatedEmailScreenKeepsItsPasswordAndError() {
        showEmail()
        refusedSignIn()
        val before = signIn.uiState.value
        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        signIn.uiState.value shouldBe before
    }

    @Test
    fun aRecreatedCreateScreenKeepsItsFormAndError() {
        showEmail()
        openCreate()
        refusedSignUp()
        val before = create.uiState.value
        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        create.uiState.value shouldBe before
    }

    @Test
    fun aRecreatedResetScreenKeepsItsError() {
        showEmail()
        openReset()
        failedReset()
        val before = reset.uiState.value
        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        reset.uiState.value shouldBe before
    }

    @Test
    fun aSignInStillRunningWhenTheScreenIsOpenedAgainKeepsItsStateAndTellsItsAnswer() {
        val held = StandardTestDispatcher()
        Dispatchers.setMain(held)
        authentication.signInAnswer = PasswordAnswer.Refused
        showEmail()
        act {
            signIn.emailChanged("sam@example.com")
            signIn.passwordChanged("wrong password")
            signIn.signIn()
        }
        back()
        openEmail()
        signIn.uiState.value shouldBe
            EmailSignInUiState(email = "sam@example.com", password = "wrong password", busy = true)
        held.scheduler.advanceUntilIdle()
        signIn.uiState.value.error shouldBe EmailSignInError.WrongEmailOrPassword
    }

    @Test
    fun anErrorThatArrivesAfterBackIsGoneAtTheNextOpening() {
        val held = StandardTestDispatcher()
        Dispatchers.setMain(held)
        authentication.resetAnswer = PasswordAnswer.TooManyAttempts
        showEmail()
        openReset()
        act {
            reset.emailChanged("sam@example.com")
            reset.sendLink()
        }
        back()
        act { held.scheduler.advanceUntilIdle() }
        openReset()
        reset.uiState.value shouldBe ResetPasswordUiState(email = "sam@example.com")
    }

    @Test
    fun signingInAnotherWayEmptiesTheCreateForm() {
        showEmail()
        openCreate()
        refusedSignUp()
        back()
        act { session.signedIn = true }
        kept() shouldBe emptyList<String>()
        act { session.signedIn = false }
        create.uiState.value shouldBe CreateAccountUiState()
    }

    @Test
    fun aSignUpStillRunningWhenTheScreenIsOpenedAgainKeepsItsForm() {
        val held = StandardTestDispatcher()
        Dispatchers.setMain(held)
        showEmail()
        openCreate()
        refusedSignUp()
        val running = create.uiState.value
        back()
        openCreate()
        create.uiState.value shouldBe running
        running.busy shouldBe true
        act { held.scheduler.advanceUntilIdle() }
        create.uiState.value.error shouldBe CreateAccountError.Failed
    }

    /** A new account is signed in before its sign-up answers. */
    @Test
    fun aSignInWhileTheSignUpRunsKeepsTheFormUntilItAnswers() {
        val answer = CompletableDeferred<Unit>()
        signUpGate = answer
        showEmail()
        openCreate()
        signUp()
        act { session.signedIn = true }
        create.uiState.value shouldBe
            CreateAccountUiState(name = "Sam", email = "sam@example.com", password = "twelve chars!", busy = true)
        kept() shouldBe emptyList<String>()
        act { answer.complete(Unit) }
        create.uiState.value shouldBe CreateAccountUiState(checkYourEmail = true, checkedEmail = "sam@example.com")
    }

    @Test
    fun aSignInAfterTheSignUpAnsweredKeepsTheCheckYourEmailState() {
        showEmail()
        openCreate()
        signUp()
        act { session.signedIn = true }
        create.uiState.value shouldBe CreateAccountUiState(checkYourEmail = true, checkedEmail = "sam@example.com")
    }
}
