package dk.bjarkebjarke.tally.signin

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.SavedStateHandle
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.account.AccountProfile
import dk.bjarkebjarke.tally.domain.session.PasswordAccount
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
 * M1-17, R1-09 (AUTH-05, AUTH-06): a new account is signed in at once, so the start gate shows "check your email"
 * before create account answers; the flow's flag must not be left set for the next sign-out.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en")
class VerifyEmailGateRouteTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val connectivity = FakeConnectivity()
    private val account = PasswordAccount(connectivity, FakePasswordAuthentication()) { 0L }
    private val createModel = CreateAccountViewModel(account, FakeProfileRepository(), SavedStateHandle())

    @Before
    fun mainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetDispatcher() = Dispatchers.resetMain()

    private fun show() =
        compose.setContent {
            TallyTheme(false) {
                val signOut =
                    SignOut(
                        connectivity,
                        FakeLocalUserData(),
                        FakeAuthentication(),
                        FakeGoogleCredentials(),
                        CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher()),
                    )
                val verifyModel =
                    VerifyEmailViewModel(
                        account,
                        signOut,
                        FakeAccountProfiles(AccountProfile("Kim", "kim@example.com")),
                    )
                VerifyEmailGateRoute(
                    createModel,
                ) { onSignedOut -> VerifyEmailRoute(verifyModel, onSignedOut = onSignedOut) }
            }
        }

    private fun createAfterTheGateShows() {
        createModel.nameChanged("Kim")
        createModel.emailChanged("kim@example.com")
        createModel.passwordChanged("twelve chars!")
        compose.runOnIdle { createModel.createAccount() }
        compose.waitForIdle()
    }

    @Test
    fun theFlagSetAfterTheGateShowsIsSpent() {
        show()
        createAfterTheGateShows()
        createModel.uiState.value.checkYourEmail shouldBe false
    }

    @Test
    fun signOutFromTheGateLeavesNoFlagBehind() {
        show()
        createAfterTheGateShows()
        compose.onNodeWithText("Sign out").performClick()
        createModel.uiState.value.checkYourEmail shouldBe false
    }

    @Test
    fun theGateStillShowsItsScreen() {
        show()
        compose.onNodeWithText("Check your email").assertExists()
        compose.onNodeWithText("We sent a link to kim@example.com. Open it, then tap Continue.").assertExists()
    }
}
