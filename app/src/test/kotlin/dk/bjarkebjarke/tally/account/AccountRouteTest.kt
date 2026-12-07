package dk.bjarkebjarke.tally.account

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.account.AccountProfile
import dk.bjarkebjarke.tally.domain.session.SignOut
import dk.bjarkebjarke.tally.testing.FakeAccountProfiles
import dk.bjarkebjarke.tally.testing.FakeAuthentication
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakeCrashReports
import dk.bjarkebjarke.tally.testing.FakeGoogleCredentials
import dk.bjarkebjarke.tally.testing.FakeLocalUserData
import dk.bjarkebjarke.tally.testing.FakeProfileRepository
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** M1-202: the route reads the signed-in account at every opening, because its view model outlives a sign-out. */
@RunWith(RobolectricTestRunner::class)
class AccountRouteTest {
    @get:Rule
    val compose = createComposeRule()

    private val sam = AccountProfile("Sam Jensen", "sam@example.com")
    private val alex = AccountProfile("Alex Holm", "alex@example.com")
    private val profiles = FakeAccountProfiles(sam)
    private val connectivity = FakeConnectivity()
    private val account =
        AccountViewModel(
            profiles,
            FakeCrashReports(),
            SignOut(
                connectivity,
                FakeLocalUserData(),
                FakeAuthentication(),
                FakeGoogleCredentials(),
                CoroutineScope(SupervisorJob()),
            ),
        )
    private val yourName = YourNameViewModel(FakeProfileRepository(), connectivity)
    private var shown by mutableStateOf(true)

    @Test
    fun eachOpeningReadsTheAccountSignedInNow() {
        compose.setContent {
            TallyTheme(
                false,
            ) { if (shown) AccountRoute(account, yourName, idleDeleteAccountViewModel(connectivity), {}, {}, {}) }
        }
        profiles.profile = alex
        shown = false
        compose.waitForIdle()
        account.uiState.value.profile shouldBe sam
        shown = true
        compose.waitForIdle()
        account.uiState.value.profile shouldBe alex
    }
}
