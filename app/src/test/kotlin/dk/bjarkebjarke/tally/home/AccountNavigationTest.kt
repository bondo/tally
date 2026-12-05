package dk.bjarkebjarke.tally.home

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.TallyApp
import dk.bjarkebjarke.tally.domain.start.HouseholdNotice
import dk.bjarkebjarke.tally.domain.start.StartStep
import dk.bjarkebjarke.tally.start.StartUiState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * M1-123 (wireframe 02, AUTH-03): the home avatar opens Account over the home, Back returns, a recreated activity keeps
 * it, and a sign-out (the start moving to sign-in) leaves it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en")
class AccountNavigationTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val avatar = context.getString(R.string.account_open)
    private val home = context.getString(R.string.lists_empty_title)
    private var state by mutableStateOf<StartUiState>(StartUiState.Ready(StartStep.Home))

    private fun show() =
        compose.setContent {
            TallyApp(
                state,
                signIn = { Text(SIGN_IN) },
                account = { onBack -> Button(onBack) { Text(ACCOUNT) } },
                avatarInitial = { "S" },
            )
        }

    @Test
    fun theAvatarOpensAccountOverTheHome() {
        show()
        compose.onNodeWithText("S", useUnmergedTree = true).assertExists()
        compose.onNodeWithContentDescription(avatar).performClick()
        compose.onNodeWithText(ACCOUNT).assertExists()
        compose.onNodeWithText(home).assertDoesNotExist()
    }

    @Test
    fun backFromAccountReturnsToTheHome() {
        show()
        compose.onNodeWithContentDescription(avatar).performClick()
        compose.onNodeWithText(ACCOUNT).performClick() // the stub's Back
        compose.onNodeWithText(home).assertExists()
        compose.onNodeWithText(ACCOUNT).assertDoesNotExist()
    }

    @Test
    fun systemBackFromAccountReturnsToTheHome() {
        show()
        compose.onNodeWithContentDescription(avatar).performClick()
        compose.waitForIdle()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        compose.onNodeWithText(home).assertExists()
        compose.onNodeWithText(ACCOUNT).assertDoesNotExist()
    }

    /** Sign-out moves the start to sign-in: Account is gone and Back does not bring it back. */
    @Test
    fun aSignOutReturnsToSignIn() {
        show()
        compose.onNodeWithContentDescription(avatar).performClick()
        state = StartUiState.Ready(StartStep.SignIn)
        compose.waitForIdle()
        compose.onNodeWithText(SIGN_IN).assertExists()
        compose.onNodeWithText(ACCOUNT).assertDoesNotExist()
        state = StartUiState.Ready(StartStep.Home)
        compose.waitForIdle()
        compose.onNodeWithText(home).assertExists()
        compose.onNodeWithText(ACCOUNT).assertDoesNotExist()
    }

    @Test
    fun accountSurvivesARecreatedActivity() {
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            TallyApp(
                state,
                account = { onBack -> Button(onBack) { Text(ACCOUNT) } },
                avatarInitial = { "S" },
            )
        }
        compose.onNodeWithContentDescription(avatar).performClick()
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText(ACCOUNT).assertExists()
    }

    /** R1-01: behind a notice the home keeps its avatar (like the household icon), inert; it does not change on OK. */
    @Test
    fun theNoticeHomeShowsTheAvatarAndItsClickDoesNothing() {
        state = StartUiState.Ready(StartStep.Notice(HouseholdNotice.HouseholdDeleted(null)))
        show()
        compose.onNodeWithText("S", useUnmergedTree = true).assertExists()
        compose.onNodeWithContentDescription(avatar).performClick()
        compose.waitForIdle()
        compose.onNodeWithText(ACCOUNT).assertDoesNotExist()
        compose.onNodeWithText(home).assertExists()
    }

    /** R1-02: the button reads "Account, Button": the initial is decorative and not part of what TalkBack announces. */
    @Test
    fun theAvatarButtonIsAnnouncedWithoutTheInitial() {
        show()
        compose.onNodeWithContentDescription(avatar).assertHasClickAction()
        compose.onNodeWithContentDescription(avatar).assert(
            SemanticsMatcher.keyNotDefined(SemanticsProperties.Text),
        )
    }

    @Test
    fun noOtherStepHasTheAvatar() {
        state = StartUiState.Ready(StartStep.SignIn)
        show()
        compose.onNodeWithContentDescription(avatar).assertDoesNotExist()
    }
}

private const val ACCOUNT = "account stub"
private const val SIGN_IN = "sign-in stub"
