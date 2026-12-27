package dk.bjarkebjarke.tally.signin

import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.account.AccountProfile
import dk.bjarkebjarke.tally.domain.session.PasswordAccount
import dk.bjarkebjarke.tally.domain.session.PasswordAnswer
import dk.bjarkebjarke.tally.domain.session.SessionEnds
import dk.bjarkebjarke.tally.domain.session.SessionNote
import dk.bjarkebjarke.tally.domain.session.SessionNoteLocalUserData
import dk.bjarkebjarke.tally.domain.session.SignOut
import dk.bjarkebjarke.tally.testing.FakeAccountProfiles
import dk.bjarkebjarke.tally.testing.FakeAuthentication
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakeGoogleCredentials
import dk.bjarkebjarke.tally.testing.FakeLocalUserData
import dk.bjarkebjarke.tally.testing.FakePasswordAuthentication
import dk.bjarkebjarke.tally.testing.FakeProfileRepository
import dk.bjarkebjarke.tally.testing.FakeSessionNoteStore
import dk.bjarkebjarke.tally.testing.FakeSessionState
import dk.bjarkebjarke.tally.testing.NothingToClear
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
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

// trace: M1-17 AUTH-05.6 AUTH-10.1
// trace: M2-374 AUTH-02.2

/**
 * M1-17, R3-01 (AUTH-05, AUTH-06, AUTH-10): sign-up with an email that has an account ends on "check your email" with
 * nobody signed in and no email sent; the screen lives only in memory, so a cold start shows the sign-in screen.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en")
class CheckYourEmailColdStartTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val steps = mutableListOf<String>()
    private val connectivity = FakeConnectivity()
    private val passwords =
        FakePasswordAuthentication(
            createUserAnswer = PasswordAnswer.EmailInUse,
            signInAnswer = PasswordAnswer.Refused, // another password than the account's
            steps = steps,
        )
    private val account = PasswordAccount(connectivity, passwords, NothingToClear) { 0L }
    private val notes = FakeSessionNoteStore(SessionNote.Ended)
    private val ends = SessionEnds(notes, { false }, { false })
    private val signOut =
        SignOut(
            connectivity,
            SessionNoteLocalUserData(FakeLocalUserData(), notes),
            FakeAuthentication(),
            FakeGoogleCredentials(),
            CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher()),
        )

    @Before
    fun mainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetDispatcher() = Dispatchers.resetMain()

    private fun CreateAccountViewModel.fill(email: String) {
        nameChanged("Kim")
        emailChanged(email)
        passwordChanged("twelve chars!")
    }

    private fun createModel(email: String = "kim@example.com") =
        CreateAccountViewModel(account, FakeProfileRepository(steps), FakeSessionState(), SavedStateHandle())
            .also { it.fill(email) }

    private fun show(model: CreateAccountViewModel) =
        compose.setContent {
            TallyTheme(false) {
                val state by model.uiState.collectAsStateWithLifecycle()
                SignInFlow(
                    signIn = { onEmail -> Text("Sign in screen", Modifier.clickable(onClick = onEmail)) },
                    emailSignIn = { _, onCreate, _ -> Text("Email screen", Modifier.clickable(onClick = onCreate)) },
                    createAccount = { onBack -> CreateAccountRoute(model, onBack) },
                    resetPassword = { _ -> },
                    checkYourEmail = state.checkYourEmail,
                    verifyEmail = {
                        val nobody = FakeAccountProfiles(AccountProfile(null, null))
                        VerifyEmailRoute(
                            VerifyEmailViewModel(account, signOut, nobody, ends),
                            email = state.checkedEmail,
                            onSignedOut = model::checkYourEmailShown,
                        )
                    },
                )
            }
        }

    @Test
    fun anExistingEmailEndsOnCheckYourEmailWithNobodySignedInAndNoEmailThenSignOutReturnsToSignIn() {
        val model =
            CreateAccountViewModel(account, FakeProfileRepository(steps), FakeSessionState(), SavedStateHandle())
        show(model)
        compose.onNodeWithText("Sign in screen").performClick()
        compose.onNodeWithText("Email screen").performClick()
        // Filled once the screen is open: opening it empties what was there (M2-180.2).
        compose.runOnIdle { model.fill("Kim@Example.com") }
        compose.onNodeWithTag(CREATE_ACCOUNT_BUTTON_TAG).performClick()
        compose.onNodeWithText("Check your email").assertExists()
        compose.onNodeWithText("We sent a link to kim@example.com. Open it, then tap Continue.").assertExists()
        steps.contains("sendEmailVerification") shouldBe false
        steps.contains("saveName") shouldBe false
        steps.contains("saveNameIfNone") shouldBe false
        compose.onNodeWithText("Sign out").performClick()
        compose.onNodeWithText("Sign in screen").assertExists()
        compose.onNodeWithText("Check your email").assertDoesNotExist()
        notes.saved.value shouldBe null // as after a sign-out of a new account, so the line does not tell them apart
    }

    @Test
    fun aColdStartShowsTheSignInScreenNotCheckYourEmail() {
        show(createModel())
        compose.onNodeWithText("Sign in screen").assertExists()
        compose.onNodeWithText("Check your email").assertDoesNotExist()
    }

    private fun showGate(model: CreateAccountViewModel) =
        compose.setContent {
            TallyTheme(false) {
                val verify =
                    VerifyEmailViewModel(
                        account,
                        signOut,
                        FakeAccountProfiles(AccountProfile("Kim", "kim@example.com")),
                        ends,
                    )
                VerifyEmailGateRoute(model) { onSignedOut -> VerifyEmailRoute(verify, onSignedOut = onSignedOut) }
            }
        }

    private fun createAfterTheGateShows(model: CreateAccountViewModel) {
        compose.runOnIdle { model.createAccount() }
        compose.waitForIdle()
    }

    // R1-09: a new account is signed in at once, so the gate shows the screen before create account answers.
    @Test
    fun theFlagSetAfterTheGateShowsIsSpent() {
        val model = createModel()
        showGate(model)
        createAfterTheGateShows(model)
        model.uiState.value.checkYourEmail shouldBe false
    }

    @Test
    fun signOutFromTheGateLeavesNoFlagBehind() {
        val model = createModel()
        showGate(model)
        createAfterTheGateShows(model)
        compose.onNodeWithText("Sign out").performClick()
        model.uiState.value.checkYourEmail shouldBe false
    }
}
