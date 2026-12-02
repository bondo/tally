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
import dk.bjarkebjarke.tally.domain.session.SignOut
import dk.bjarkebjarke.tally.testing.FakeAccountProfiles
import dk.bjarkebjarke.tally.testing.FakeAuthentication
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakeGoogleCredentials
import dk.bjarkebjarke.tally.testing.FakeLocalUserData
import dk.bjarkebjarke.tally.testing.FakePasswordAuthentication
import dk.bjarkebjarke.tally.testing.FakeProfileRepository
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
    private val passwords = FakePasswordAuthentication(createUserAnswer = PasswordAnswer.EmailInUse, steps = steps)
    private val account = PasswordAccount(connectivity, passwords) { 0L }
    private val signOut =
        SignOut(
            connectivity,
            FakeLocalUserData(),
            FakeAuthentication(),
            FakeGoogleCredentials(),
            CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher()),
        )

    @Before
    fun mainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetDispatcher() = Dispatchers.resetMain()

    private fun createModel() = CreateAccountViewModel(account, FakeProfileRepository(steps), SavedStateHandle())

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
                        VerifyEmailRoute(
                            VerifyEmailViewModel(account, signOut, FakeAccountProfiles(AccountProfile(null, null))),
                            email = state.checkedEmail,
                            onSignedOut = model::checkYourEmailShown,
                        )
                    },
                )
            }
        }

    @Test
    fun anExistingEmailEndsOnCheckYourEmailWithNobodySignedInAndNoEmailSent() {
        val model = createModel()
        model.nameChanged("Kim")
        model.emailChanged("kim@example.com")
        model.passwordChanged("twelve chars!")
        show(model)
        compose.onNodeWithText("Sign in screen").performClick()
        compose.onNodeWithText("Email screen").performClick()
        compose.onNodeWithTag(CREATE_ACCOUNT_BUTTON_TAG).performClick()
        compose.onNodeWithText("Check your email").assertExists()
        compose.onNodeWithText("We sent a link to kim@example.com. Open it, then tap Continue.").assertExists()
        steps.contains("sendEmailVerification") shouldBe false
        steps.contains("saveName") shouldBe false
    }

    @Test
    fun aColdStartShowsTheSignInScreenNotCheckYourEmail() {
        show(createModel())
        compose.onNodeWithText("Sign in screen").assertExists()
        compose.onNodeWithText("Check your email").assertDoesNotExist()
    }

    @Test
    fun signOutOnTheScreenWithNobodySignedInReturnsToSignInAndTheAddressIsLowerCase() {
        val model = createModel()
        model.nameChanged("Kim")
        model.emailChanged("Kim@Example.com")
        model.passwordChanged("twelve chars!")
        show(model)
        compose.onNodeWithText("Sign in screen").performClick()
        compose.onNodeWithText("Email screen").performClick()
        compose.onNodeWithTag(CREATE_ACCOUNT_BUTTON_TAG).performClick()
        compose.onNodeWithText("We sent a link to kim@example.com. Open it, then tap Continue.").assertExists()
        compose.onNodeWithText("Sign out").performClick()
        compose.onNodeWithText("Sign in screen").assertExists()
        compose.onNodeWithText("Check your email").assertDoesNotExist()
    }
}
