package dk.bjarkebjarke.tally.account

import androidx.activity.ComponentActivity
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.test.espresso.Espresso
import dk.bjarkebjarke.tally.NoOpDeleteActions
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.account.AccountProfile
import dk.bjarkebjarke.tally.domain.account.OwnLists
import dk.bjarkebjarke.tally.testing.FakeAccountProfiles
import dk.bjarkebjarke.tally.testing.FakeDeletionMarker
import dk.bjarkebjarke.tally.testing.FakeSessionState
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldNotBeSameInstanceAs
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// trace: M3-13.3.1 AUTH-04.5
// trace: M3-13.3.1.1 AUTH-04.5

/** M3-13.3.1 (AUTH-04.5, wireframe 52): an account deletion that takes days; each opening of Tally goes on with it. */
@RunWith(RobolectricTestRunner::class)
class NextDayDialogTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val scenario get() = compose.activityRule.scenario
    private val takesDays = MutableStateFlow(true)

    private fun show() =
        compose.setContent {
            CloseWhenLeft(takesDays) { it }
            TallyTheme(false) {
                DeleteAccountDialogs(DeleteAccountUiState(step = DeleteAccountStep.NextDay), NoOpDeleteActions)
            }
        }

    private fun assertFinishing(expected: Boolean) {
        compose.waitForIdle()
        scenario.onActivity { it.isFinishing shouldBe expected }
    }

    @Test
    @Config(qualifiers = "en")
    fun itSaysThatTheListsAreGoneAndTheRestGoesOnAndItsOneButtonClosesTheApp() {
        show()
        compose.onNodeWithText("Your account is being deleted").assertExists()
        compose
            .onNodeWithText(
                "Your lists are already gone for everyone. Deleting their history takes more than one day. " +
                    "Open Tally once a day, and it goes on by itself. " +
                    "On the last day you sign in once more, and then your account is deleted.",
            ).assertExists()
        compose.onAllNodes(hasClickAction()).assertCountEquals(1)
        compose.runOnIdle { compose.activity.isFinishing shouldBe false }
        compose.onNodeWithText("Close Tally").performClick()
        compose.runOnIdle { compose.activity.isFinishing shouldBe true }
    }

    @Test
    @Config(qualifiers = "da")
    fun inDanish() {
        show()
        compose.onNodeWithText("Din konto bliver slettet").assertExists()
        compose
            .onNodeWithText(
                "Dine lister er allerede væk for alle. Det tager mere end én dag at slette deres historik. " +
                    "Åbn Tally en gang om dagen, så fortsætter sletningen af sig selv. " +
                    "Den sidste dag logger du ind én gang til, og så slettes din konto.",
            ).assertExists()
        compose.onNodeWithText("Luk Tally").assertExists()
    }

    @Test
    @Config(qualifiers = "en")
    fun aDeletionOnAccountEndsWithItAndItIsThereAgainBackOnAccount() {
        val marker = FakeDeletionMarker()
        val deletion = idleDeleteAccount(answers = IdleServer(ownLists = OwnLists.Waiting), marker = marker)
        val profiles = FakeAccountProfiles(AccountProfile("Sam", "sam@example.com", hasPassword = true))
        val viewModel = DeleteAccountViewModel(deletion, profiles, FakeSessionState(signedIn = true))
        compose.setContent {
            val state by viewModel.uiState.collectAsState()
            TallyTheme(false) { DeleteAccountDialogs(state, NoOpDeleteActions) }
        }
        viewModel.start()
        compose.runOnIdle { viewModel.confirm() }
        viewModel.passwordChanged("correct horse battery")
        viewModel.submitPassword()
        compose.runOnIdle { viewModel.closed() }
        compose.onNodeWithText("Your account is being deleted").assertExists()
        viewModel.uiState.value shouldBe DeleteAccountUiState(step = DeleteAccountStep.NextDay)
        marker.saved shouldBe "me"
    }

    /** Its button is the one way on: behind the dialog a list could be made that is then deleted. */
    @Test
    fun backLeavesTheDialogAndTheAppOpen() {
        show()
        Espresso.pressBackUnconditionally()
        assertFinishing(false)
        compose.onNodeWithTag(DELETE_ACCOUNT_NEXT_DAY_TAG).assertExists()
    }

    /** Else the app would still show this on the next day, with no start that goes on. */
    @Test
    fun leavingTheAppClosesItTooSoThatOpeningItIsANewStart() {
        show()
        scenario.moveToState(Lifecycle.State.STARTED)
        assertFinishing(false) // another window over it
        scenario.moveToState(Lifecycle.State.CREATED)
        assertFinishing(true)
    }

    @Test
    fun aDeletionThatEndsSoWhileTheAppIsInTheBackgroundClosesItThen() {
        takesDays.value = false
        show()
        scenario.moveToState(Lifecycle.State.CREATED)
        assertFinishing(false) // the deletion still runs
        takesDays.value = true
        assertFinishing(true)
    }

    /** Another window has the focus, as in split screen, but Tally is still seen: its dialog shows. */
    @Test
    fun aDeletionThatEndsSoWhileTheAppIsOnlyPausedLeavesItOpen() {
        takesDays.value = false
        show()
        scenario.moveToState(Lifecycle.State.STARTED)
        takesDays.value = true
        assertFinishing(false)
    }

    @Test
    fun aRotationDoesNotCloseTheApp() {
        show()
        compose.waitForIdle()
        val first = compose.activity
        scenario.recreate()
        scenario.onActivity { it shouldNotBeSameInstanceAs first }
        first.isFinishing shouldBe false
    }
}
