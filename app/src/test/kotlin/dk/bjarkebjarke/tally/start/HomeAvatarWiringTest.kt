package dk.bjarkebjarke.tally.start

import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.lifecycle.Lifecycle
import com.google.firebase.FirebaseApp
import dagger.hilt.android.testing.BindValue
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import dagger.hilt.android.testing.UninstallModules
import dk.bjarkebjarke.tally.MainActivity
import dk.bjarkebjarke.tally.connectivity.ConnectivityModule
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.account.AccountProfile
import dk.bjarkebjarke.tally.domain.account.AccountProfiles
import dk.bjarkebjarke.tally.domain.account.ProfileRepository
import dk.bjarkebjarke.tally.domain.connectivity.Connectivity
import dk.bjarkebjarke.tally.domain.connectivity.ConnectivityUpdates
import dk.bjarkebjarke.tally.domain.session.Authentication
import dk.bjarkebjarke.tally.domain.session.GoogleCredentials
import dk.bjarkebjarke.tally.domain.session.LocalUserData
import dk.bjarkebjarke.tally.domain.session.PasswordAuthentication
import dk.bjarkebjarke.tally.domain.session.SecondFactorResolver
import dk.bjarkebjarke.tally.domain.session.SessionState
import dk.bjarkebjarke.tally.domain.start.EmailVerification
import dk.bjarkebjarke.tally.domain.start.HouseholdNotices
import dk.bjarkebjarke.tally.domain.start.NameState
import dk.bjarkebjarke.tally.domain.start.UpdateGate
import dk.bjarkebjarke.tally.session.SessionModule
import dk.bjarkebjarke.tally.testing.FakeAccountProfiles
import dk.bjarkebjarke.tally.testing.FakeAuthentication
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakeEmailVerification
import dk.bjarkebjarke.tally.testing.FakeGoogleCredentials
import dk.bjarkebjarke.tally.testing.FakeHouseholdNotices
import dk.bjarkebjarke.tally.testing.FakeLocalUserData
import dk.bjarkebjarke.tally.testing.FakeNameState
import dk.bjarkebjarke.tally.testing.FakePasswordAuthentication
import dk.bjarkebjarke.tally.testing.FakeProfileRepository
import dk.bjarkebjarke.tally.testing.FakeSecondFactorResolver
import dk.bjarkebjarke.tally.testing.FakeSessionState
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.flowOf
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * M1-195 (AUTH-12): the real activity signed in at the home. Its avatar's letter is the saved name's (Account's "Your
 * name", M1-39.4), not the sign-in profile's, and it follows a rename.
 */
@HiltAndroidTest
@UninstallModules(SessionModule::class, GateModule::class, ConnectivityModule::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class)
class HomeAvatarWiringTest {
    @get:Rule(order = 0)
    val hilt = HiltAndroidRule(this)

    /**
     * The activity builds its household sources at once, and they ask for FirebaseAuth; TallyApplication starts
     * Firebase in the app, the Hilt test application does not (#1238). Before the rule that starts the activity.
     */
    @get:Rule(order = 1)
    val firebase =
        object : ExternalResource() {
            override fun before() {
                FirebaseApp.initializeApp(RuntimeEnvironment.getApplication())
            }
        }

    @get:Rule(order = 2)
    val compose = createAndroidComposeRule<MainActivity>()

    private val fakeConnectivity = FakeConnectivity(online = true)

    @BindValue
    @JvmField
    val session: SessionState = FakeSessionState(signedIn = true)

    @BindValue
    @JvmField
    val connectivity: Connectivity = fakeConnectivity

    @BindValue
    @JvmField
    val connectivityUpdates: ConnectivityUpdates = fakeConnectivity

    @BindValue
    @JvmField
    val credentials: GoogleCredentials = FakeGoogleCredentials()

    @BindValue
    @JvmField
    val passwordAuthentication: PasswordAuthentication = FakePasswordAuthentication()

    @BindValue
    @JvmField
    val secondFactorResolver: SecondFactorResolver = FakeSecondFactorResolver()

    @BindValue
    @JvmField
    val authentication: Authentication = FakeAuthentication()

    @BindValue
    @JvmField
    val update: UpdateGate = UpdateGate { flowOf(false) }

    @BindValue
    @JvmField
    val email: EmailVerification = FakeEmailVerification()

    @BindValue
    @JvmField
    val name: NameState = FakeNameState()

    private val fakeProfiles = FakeProfileRepository()

    @BindValue
    @JvmField
    val profiles: ProfileRepository = fakeProfiles

    @BindValue
    @JvmField
    val notices: HouseholdNotices = FakeHouseholdNotices()

    @BindValue
    @JvmField
    val firestoreSession: FirestoreSession = FirestoreSession()

    /** The sign-in's profile: its letter, "S", is what the home showed before the saved name was read. */
    @BindValue
    @JvmField
    val accountProfiles: AccountProfiles = FakeAccountProfiles(AccountProfile("Sam Jensen", "sam@example.com"))

    @BindValue
    @JvmField
    val userData: LocalUserData = FakeLocalUserData()

    /** The avatar button clears its semantics (its description is "Account"), so its letter is in the unmerged tree. */
    private fun letterShown(letter: String) =
        compose.waitUntil(TIMEOUT_MS) {
            compose.onAllNodesWithText(letter, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }

    @Test
    fun theHomeAvatarShowsTheSavedNamesLetterAndFollowsARename() {
        fakeProfiles.name.value = "Zoe"
        letterShown("Z")
        compose.onNodeWithText("S", useUnmergedTree = true).assertDoesNotExist()
        fakeProfiles.name.value = "Mia"
        letterShown("M")
        compose.onNodeWithText("Z", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun theHomeAvatarShowsTheSignInProfilesLetterUntilTheNameIsRead() {
        letterShown("S")
    }

    // trace: M2-117 HH-06.7 HH-06.8
    @Test
    fun theActivityComingBackToTheFrontAsksTheSelfHealToCheckAgain() {
        letterShown("S")
        val asked = (notices as FakeHouseholdNotices).rechecks
        compose.waitUntil(TIMEOUT_MS) { asked.isNotEmpty() } // the start's own ask, on the application scope
        asked.clear()
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitUntil(TIMEOUT_MS) { asked.isNotEmpty() }
        asked shouldBe listOf(false)
    }

    private companion object {
        const val TIMEOUT_MS = 5_000L
    }
}
