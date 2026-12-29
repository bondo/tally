package dk.bjarkebjarke.tally.start

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.TallyAppNoOps
import dk.bjarkebjarke.tally.account.idleDeleteAccount
import dk.bjarkebjarke.tally.domain.account.AccountProfile
import dk.bjarkebjarke.tally.domain.account.ProfileRepository
import dk.bjarkebjarke.tally.testing.FakeAccountProfiles
import dk.bjarkebjarke.tally.testing.FakeEmailVerification
import dk.bjarkebjarke.tally.testing.FakeHouseholdNotices
import dk.bjarkebjarke.tally.testing.FakeLists
import dk.bjarkebjarke.tally.testing.FakeNameState
import dk.bjarkebjarke.tally.testing.FakeProfileRepository
import dk.bjarkebjarke.tally.testing.FakeSessionState
import dk.bjarkebjarke.tally.testing.FakeUpdateGate
import dk.bjarkebjarke.tally.trace.AndroidSectionTracer
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

// trace: M1-39.2 AUTH-01.5 AUTH-12.2 AUTH-12.3

/**
 * M1-39.2 (AUTH-12, P10): the name step at start, as the root hosts it. The real [StartViewModel] and
 * [NameStepViewModel] run against fakes; saving a name passes the name gate, as Firestore's queued write does.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class NameStepRoutingTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val session = FakeSessionState().apply { signedIn = true }
    private val name = FakeNameState().apply { isSaved = false }
    private val profiles = FakeProfileRepository()
    private val saved = profiles.saved
    private val names =
        object : ProfileRepository by profiles {
            override suspend fun saveName(name: String) {
                profiles.saveName(name)
                this@NameStepRoutingTest.name.isSaved = true
            }
        }
    private val accounts = FakeAccountProfiles(AccountProfile(name = "Sam Jensen", email = "sam@example.com"))
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val applicationScope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher())
    private val title = context.getString(R.string.gate_name_title)
    private val home = context.getString(R.string.lists_empty_title)

    private val step = NameStepViewModel(accounts, names, SavedStateHandle())

    /** The names the step's route handed its screen while composing, its first frame first. */
    private val composedNames = mutableListOf<String>()

    private fun show() {
        val start =
            StartViewModel(
                FakeUpdateGate(),
                session,
                LaterGates(FakeEmailVerification(), name, FakeHouseholdNotices(), AndroidSectionTracer, idleSignOut()),
                applicationScope,
                ResumeDeletion(idleDeleteAccount(), FakeAccountProfiles()),
                StartListDeletes(FakeLists("me"), noPrune(), noneLost(), applicationScope),
            )
        compose.setContent {
            TallyAppNoOps(
                start,
                enterName = {
                    // Records the state the route itself hands its screen, its first frame first.
                    NameStepRoute(step, Modifier) { state, actions, modifier ->
                        composedNames += state.name
                        NameStepScreen(state, actions, modifier)
                    }
                },
            )
        }
    }

    @After
    fun endTheApplicationScope() {
        applicationScope.cancel()
    }

    @Test
    fun theStepIsPrefilledWithTheGoogleNameAndContinueSavesItAndOpensTheHome() {
        show()
        compose.onNodeWithText(title).assertExists()
        compose.onNodeWithText("Sam Jensen").assertExists()
        compose.onNodeWithText("sam@example.com", substring = true).assertDoesNotExist() // members never see emails
        compose.onNodeWithTag(NAME_STEP_CONTINUE_TAG).performClick()
        compose.waitForIdle()
        saved shouldBe listOf("Sam Jensen")
        compose.onNodeWithText(home).assertExists()
        compose.onNodeWithText(title).assertDoesNotExist()
    }

    @Test
    fun aChangedNameIsSavedTrimmed() {
        show()
        compose.onNode(hasSetTextAction()).performTextClearance()
        compose.onNode(hasSetTextAction()).performTextInput(" Sam ")
        compose.onNodeWithTag(NAME_STEP_CONTINUE_TAG).performClick()
        compose.waitForIdle()
        saved shouldBe listOf("Sam")
    }

    @Test
    fun anEmptyNameStaysOnTheStepWithItsErrorAndSavesNothing() {
        show()
        compose.onNode(hasSetTextAction()).performTextClearance()
        compose.onNodeWithTag(NAME_STEP_CONTINUE_TAG).performClick()
        compose.onNodeWithText(context.getString(R.string.create_account_name_empty)).assertExists()
        compose.onNodeWithText(title).assertExists()
        saved shouldBe emptyList()
    }

    /** No back arrow, and system Back is not taken: it leaves the app, and nothing is saved. */
    @Test
    fun systemBackLeavesTheAppAndSavesNothing() {
        show()
        compose.onNodeWithText(title).assertExists()
        compose.activity.onBackPressedDispatcher
            .hasEnabledCallbacks()
            .shouldBe(false)
        compose.activity.onBackPressedDispatcher.onBackPressed()
        compose.waitForIdle()
        compose.activity.isFinishing shouldBe true // Robolectric finishes it; API 31+ moves a root task back instead
        saved shouldBe emptyList()
    }

    /**
     * The view model outlives a sign-out in its activity: when another account reaches the step, its first frame
     * already shows that account's name, never what the last one typed.
     */
    @Test
    fun anotherAccountsFirstFrameShowsItsOwnName() {
        step.nameChanged("Sammy")
        accounts.profile = AccountProfile(name = "Kim Larsen", email = "kim@example.com")
        show()
        composedNames.first() shouldBe "Kim Larsen"
        compose.onNodeWithText("Sammy").assertDoesNotExist()
    }
}
