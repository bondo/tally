package dk.bjarkebjarke.tally.home

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import dk.bjarkebjarke.tally.TallyAppNoOps
import dk.bjarkebjarke.tally.domain.start.HouseholdNotice
import dk.bjarkebjarke.tally.domain.start.StartStep
import dk.bjarkebjarke.tally.start.StartUiState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// trace: M1-123 AUTH-03
// trace: M2-49.5.5 AUTH-09.1

/**
 * M1-123 (wireframe 02, AUTH-03; M2-49.5.5: the two-step entry): the home avatar opens Account over the home, Back
 * returns, a recreated activity keeps it, and a sign-out (the start moving to sign-in) leaves it.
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

    private var accountBack: () -> Unit = {}
    private val accountStub: @Composable (() -> Unit, () -> Unit, () -> Unit, () -> Unit) -> Unit =
        { onBack, onChangePassword, onTurnOnTwoStep, _ ->
            accountBack = onBack
            Column {
                Button(onBack) { Text(ACCOUNT) }
                Button(onChangePassword) { Text(OPEN_CHANGE_PASSWORD) }
                Button(onTurnOnTwoStep) { Text(OPEN_TOTP) }
            }
        }
    private val changePasswordStub: @Composable (() -> Unit) -> Unit = { onClose -> Button(onClose) { Text(CHANGE) } }
    private val totpStub: @Composable (() -> Unit) -> Unit = { onClose -> Button(onClose) { Text(TOTP) } }

    private fun systemBack() {
        compose.waitForIdle()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun show() =
        compose.setContent {
            TallyAppNoOps(
                state,
                signIn = { Text(SIGN_IN) },
                account = accountStub,
                changePassword = changePasswordStub,
                totpEnrol = totpStub,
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

    /** Sign-out moves the start to sign-in: Account and Change password are gone and Back does not bring them back. */
    @Test
    fun aSignOutReturnsToSignIn() {
        show()
        compose.onNodeWithContentDescription(avatar).performClick()
        compose.onNodeWithText(OPEN_CHANGE_PASSWORD).performClick()
        state = StartUiState.Ready(StartStep.SignIn)
        compose.waitForIdle()
        compose.onNodeWithText(SIGN_IN).assertExists()
        compose.onNodeWithText(ACCOUNT).assertDoesNotExist()
        state = StartUiState.Ready(StartStep.Home)
        compose.waitForIdle()
        compose.onNodeWithText(home).assertExists()
        compose.onNodeWithText(ACCOUNT).assertDoesNotExist()
        compose.onNodeWithText(CHANGE).assertDoesNotExist()
    }

    /** Account, and Change password over it (M1-22.3), survive a recreated activity; Back still returns to Account. */
    @Test
    fun accountSurvivesARecreatedActivity() {
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            TallyAppNoOps(
                state,
                account = accountStub,
                changePassword = changePasswordStub,
                totpEnrol = totpStub,
                avatarInitial = { "S" },
            )
        }
        compose.onNodeWithContentDescription(avatar).performClick()
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText(ACCOUNT).assertExists()
        compose.onNodeWithText(OPEN_CHANGE_PASSWORD).performClick()
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText(CHANGE).assertExists()
        systemBack()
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

    /** System Back goes one screen at a time: Change password, Account, the home; Account opens again on its own. */
    @Test
    fun systemBackFromChangePasswordReturnsToAccountThenTheHome() {
        show()
        compose.onNodeWithContentDescription(avatar).performClick()
        compose.onNodeWithText(OPEN_CHANGE_PASSWORD).performClick()
        systemBack()
        compose.onNodeWithText(ACCOUNT).assertExists()
        compose.onNodeWithText(CHANGE).assertDoesNotExist()
        systemBack()
        compose.onNodeWithText(home).assertExists()
        compose.onNodeWithContentDescription(avatar).performClick()
        compose.onNodeWithText(ACCOUNT).assertExists()
        compose.onNodeWithText(CHANGE).assertDoesNotExist()
    }

    /** R1-02 on #624: a late Back of a screen no longer on top (it stays clickable while it leaves) does nothing. */
    @Test
    fun aStaleBackOfAccountLeavesChangePasswordOpen() {
        show()
        compose.onNodeWithContentDescription(avatar).performClick()
        compose.onNodeWithText(OPEN_CHANGE_PASSWORD).performClick()
        compose.runOnUiThread(accountBack)
        compose.onNodeWithText(CHANGE).assertExists()
    }

    /** M2-49.5.5: Account's two-step entry opens enrol over Account; its Back, also the system's, returns. */
    @Test
    fun theTwoStepEntryOpensEnrolOverAccountAndBackReturnsToAccount() {
        show()
        compose.onNodeWithContentDescription(avatar).performClick()
        compose.onNodeWithText(OPEN_TOTP).performClick()
        compose.onNodeWithText(TOTP).assertExists()
        compose.onNodeWithText(ACCOUNT).assertDoesNotExist()
        compose.onNodeWithText(TOTP).performClick() // the stub's close
        compose.onNodeWithText(ACCOUNT).assertExists()
        compose.onNodeWithText(OPEN_TOTP).performClick()
        systemBack()
        compose.onNodeWithText(ACCOUNT).assertExists()
        compose.onNodeWithText(TOTP).assertDoesNotExist()
        systemBack()
        compose.onNodeWithText(home).assertExists()
    }

    @Test
    fun theEnrolScreenSurvivesARecreatedActivity() {
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            TallyAppNoOps(state, account = accountStub, totpEnrol = totpStub, avatarInitial = { "S" })
        }
        compose.onNodeWithContentDescription(avatar).performClick()
        compose.onNodeWithText(OPEN_TOTP).performClick()
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText(TOTP).assertExists()
    }

    /** Sign-out, or the start moving to sign-in when nobody is signed in any more, leaves the enrol screen too. */
    @Test
    fun aSignOutLeavesTheEnrolScreen() {
        show()
        compose.onNodeWithContentDescription(avatar).performClick()
        compose.onNodeWithText(OPEN_TOTP).performClick()
        state = StartUiState.Ready(StartStep.SignIn)
        compose.waitForIdle()
        compose.onNodeWithText(SIGN_IN).assertExists()
        compose.onNodeWithText(TOTP).assertDoesNotExist()
        state = StartUiState.Ready(StartStep.Home)
        compose.waitForIdle()
        compose.onNodeWithText(TOTP).assertDoesNotExist()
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
private const val OPEN_CHANGE_PASSWORD = "change password row stub"
private const val CHANGE = "change password stub"
private const val OPEN_TOTP = "two-step row stub"
private const val TOTP = "two-step stub"
