package dk.bjarkebjarke.tally.signin

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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
import dk.bjarkebjarke.tally.testing.NothingToClear
import dk.bjarkebjarke.tally.testing.sessionEnds
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** M1-202: opening the check your email screen reads the account signed in now, not the one it began with. */
@RunWith(RobolectricTestRunner::class)
class VerifyEmailRouteTest {
    @get:Rule
    val compose = createComposeRule()

    private val connectivity = FakeConnectivity()
    private val profiles = FakeAccountProfiles(AccountProfile("Kim", "kim@example.com"))
    private val passwords = FakePasswordAuthentication()
    private val account = PasswordAccount(connectivity, passwords, NothingToClear) { 0L }
    private val viewModel =
        VerifyEmailViewModel(
            account,
            SignOut(
                connectivity,
                FakeLocalUserData(),
                FakeAuthentication(),
                FakeGoogleCredentials(),
                CoroutineScope(SupervisorJob()),
            ),
            profiles,
            sessionEnds(),
        )

    // trace: M2-373.1 AUTH-06.9 AUTH-10.1
    @Test
    @Config(qualifiers = "en")
    fun anEmailThatHasAnAccountSaysThatItCouldNotBeSentWithNobodySignedIn() {
        profiles.profile = AccountProfile(null, null)
        passwords.createUserAnswer = PasswordAnswer.EmailInUse
        passwords.signInAnswer = PasswordAnswer.NoConnection
        runBlocking { account.createAccount("kim@example.com", "twelve chars!") {} }
        compose.setContent {
            TallyTheme(false) { VerifyEmailRoute(viewModel, email = "kim@example.com", onSignedOut = {}) }
        }
        compose.onNodeWithText("The email could not be sent. Tap Send again.").assertExists()
        passwords.verificationAnswer = PasswordAnswer.NotSignedIn
        compose.onNodeWithText("Send again").performClick()
        compose.onNodeWithText("We sent a link to kim@example.com. Open it, then tap Continue.").assertExists()
    }

    @Test
    fun openingShowsTheAccountSignedInNow() {
        profiles.profile = AccountProfile("Alex", "alex@example.com")
        compose.setContent { TallyTheme(false) { VerifyEmailRoute(viewModel, onSignedOut = {}) } }
        compose.waitForIdle()
        viewModel.uiState.value.email shouldBe "alex@example.com"
        compose.onNodeWithText("alex@example.com", substring = true).assertExists()
    }
}
