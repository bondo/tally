package dk.bjarkebjarke.tally.signin

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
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
import dk.bjarkebjarke.tally.testing.NothingToClear
import dk.bjarkebjarke.tally.testing.sessionEnds
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** M1-202: opening the check your email screen reads the account signed in now, not the one it began with. */
@RunWith(RobolectricTestRunner::class)
class VerifyEmailRouteTest {
    @get:Rule
    val compose = createComposeRule()

    private val connectivity = FakeConnectivity()
    private val profiles = FakeAccountProfiles(AccountProfile("Kim", "kim@example.com"))
    private val viewModel =
        VerifyEmailViewModel(
            PasswordAccount(connectivity, FakePasswordAuthentication(), NothingToClear) { 0L },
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

    @Test
    fun openingShowsTheAccountSignedInNow() {
        profiles.profile = AccountProfile("Alex", "alex@example.com")
        compose.setContent { TallyTheme(false) { VerifyEmailRoute(viewModel, onSignedOut = {}) } }
        compose.waitForIdle()
        viewModel.uiState.value.email shouldBe "alex@example.com"
        compose.onNodeWithText("alex@example.com", substring = true).assertExists()
    }
}
