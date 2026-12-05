package dk.bjarkebjarke.tally.start

import android.content.Context
import androidx.activity.ComponentActivity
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
import dk.bjarkebjarke.tally.TallyApp
import dk.bjarkebjarke.tally.domain.account.AccountProfile
import dk.bjarkebjarke.tally.domain.account.ProfileRepository
import dk.bjarkebjarke.tally.testing.FakeAccountProfiles
import dk.bjarkebjarke.tally.testing.FakeEmailVerification
import dk.bjarkebjarke.tally.testing.FakeHouseholdNotices
import dk.bjarkebjarke.tally.testing.FakeNameState
import dk.bjarkebjarke.tally.testing.FakeSessionState
import dk.bjarkebjarke.tally.testing.FakeUpdateGate
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * M1-39.2 (AUTH-12, P10): the name step at start, as the root hosts it. The real [StartViewModel] and
 * [NameStepViewModel] run against fakes; saving a name passes the name gate, as Firestore's queued write does.
 */
@RunWith(RobolectricTestRunner::class)
class NameStepRoutingTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val session = FakeSessionState().apply { signedIn = true }
    private val name = FakeNameState().apply { isSaved = false }
    private val saved = mutableListOf<String>()
    private val names =
        object : ProfileRepository {
            override suspend fun saveName(name: String) {
                saved += name
                this@NameStepRoutingTest.name.isSaved = true
            }
        }
    private val accounts = FakeAccountProfiles(AccountProfile(name = "Sam Jensen", email = "sam@example.com"))
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val title = context.getString(R.string.gate_name_title)
    private val home = context.getString(R.string.lists_empty_title)

    @Before
    fun start() {
        val start =
            StartViewModel(
                FakeUpdateGate(),
                session,
                FakeEmailVerification(),
                name,
                FakeHouseholdNotices(),
                applicationScope,
            )
        val step = NameStepViewModel(accounts, names, SavedStateHandle())
        compose.setContent { TallyApp(start, enterName = { NameStepRoute(step) }) }
    }

    @After
    fun endTheApplicationScope() {
        applicationScope.cancel()
    }

    @Test
    fun theStepIsPrefilledWithTheGoogleNameAndContinueSavesItAndOpensTheHome() {
        compose.onNodeWithText(title).assertExists()
        compose.onNodeWithText("Sam Jensen").assertExists()
        compose.onNodeWithTag(NAME_STEP_CONTINUE_TAG).performClick()
        compose.waitForIdle()
        saved shouldBe listOf("Sam Jensen")
        compose.onNodeWithText(home).assertExists()
        compose.onNodeWithText(title).assertDoesNotExist()
    }

    @Test
    fun aChangedNameIsSavedTrimmed() {
        compose.onNode(hasSetTextAction()).performTextClearance()
        compose.onNode(hasSetTextAction()).performTextInput(" Sam ")
        compose.onNodeWithTag(NAME_STEP_CONTINUE_TAG).performClick()
        compose.waitForIdle()
        saved shouldBe listOf("Sam")
    }

    @Test
    fun anEmptyNameStaysOnTheStepWithItsErrorAndSavesNothing() {
        compose.onNode(hasSetTextAction()).performTextClearance()
        compose.onNodeWithTag(NAME_STEP_CONTINUE_TAG).performClick()
        compose.onNodeWithText(context.getString(R.string.create_account_name_empty)).assertExists()
        compose.onNodeWithText(title).assertExists()
        saved shouldBe emptyList()
    }

    /** No back arrow, and system Back is not taken: it leaves the app, and nothing is saved. */
    @Test
    fun systemBackLeavesTheAppAndSavesNothing() {
        compose.onNodeWithText(title).assertExists()
        compose.activity.onBackPressedDispatcher
            .hasEnabledCallbacks()
            .shouldBe(false)
        compose.activity.onBackPressedDispatcher.onBackPressed()
        compose.waitForIdle()
        compose.activity.isFinishing shouldBe true
        saved shouldBe emptyList()
    }
}
