package dk.bjarkebjarke.tally.account

import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import dk.bjarkebjarke.tally.TallyApp
import dk.bjarkebjarke.tally.domain.account.AccountProfile
import dk.bjarkebjarke.tally.domain.session.PasswordAccount
import dk.bjarkebjarke.tally.domain.session.SignOut
import dk.bjarkebjarke.tally.domain.start.StartStep
import dk.bjarkebjarke.tally.start.StartUiState
import dk.bjarkebjarke.tally.testing.FakeAccountProfiles
import dk.bjarkebjarke.tally.testing.FakeAuthentication
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakeCrashReports
import dk.bjarkebjarke.tally.testing.FakeGoogleCredentials
import dk.bjarkebjarke.tally.testing.FakeLocalUserData
import dk.bjarkebjarke.tally.testing.FakePasswordAuthentication
import dk.bjarkebjarke.tally.testing.FakeProfileRepository
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * M1-22.3 (AUTH-11, wireframes 18 and 32): Account and Change password with their view models as the app hosts them:
 * Account → Change password → Back, a changed password back on Account with "Password changed", and the form empty
 * when the row opens it again.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en")
class AccountScreensTest {
    @get:Rule
    val compose = createComposeRule()

    private val connectivity = FakeConnectivity()
    private val passwords = FakePasswordAuthentication()
    private val changePassword = ChangePasswordViewModel(PasswordAccount(connectivity, passwords) { 0L })
    private val account =
        AccountViewModel(
            FakeAccountProfiles(AccountProfile("Sam Jensen", "sam@example.com", hasPassword = true)),
            FakeCrashReports(),
            SignOut(
                connectivity,
                FakeLocalUserData(),
                FakeAuthentication(),
                FakeGoogleCredentials(),
                CoroutineScope(SupervisorJob()),
            ),
        )
    private val screens =
        AccountScreens(account, YourNameViewModel(FakeProfileRepository(), connectivity), changePassword)

    private fun typeAndChange(new: String) {
        compose.onAllNodes(hasSetTextAction())[0].performTextInput("old password 1")
        compose.onAllNodes(hasSetTextAction())[1].performTextInput(new)
    }

    private fun openAccount() {
        compose.setContent {
            TallyApp(
                StartUiState.Ready(StartStep.Home),
                account = { onBack, onChangePassword -> screens.Account(onBack, onChangePassword) },
                changePassword = { onClose -> screens.ChangePassword(onClose) },
                avatarInitial = { "S" },
            )
        }
        compose.onNodeWithContentDescription("Account").performClick()
    }

    @Test
    fun backKeepsNothingAndAChangedPasswordReturnsToAccountWithPasswordChanged() {
        openAccount()
        compose.onNodeWithText("Change password").performClick()
        typeAndChange("short")
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Password changed").assertDoesNotExist()
        changePassword.uiState.value shouldBe ChangePasswordUiState() // the typed passwords are gone
        compose.onNodeWithText("Change password").performClick()
        typeAndChange("a new password 2")
        compose.onNodeWithTag(CHANGE_PASSWORD_BUTTON_TAG).performClick()
        compose.waitForIdle()
        passwords.passwords shouldBe listOf("old password 1", "a new password 2")
        compose.onNodeWithTag(CHANGE_PASSWORD_TITLE_TAG).assertDoesNotExist()
        compose.onNodeWithText("Password changed").assertExists()
        account.uiState.value.passwordChanged shouldBe false
    }

    /** A change that Firebase answers after Back (the form left while busy) is told on Account. */
    @Test
    fun aChangeThatEndsAfterBackIsToldOnAccount() {
        openAccount()
        changePassword.currentPasswordChanged("old password 1")
        changePassword.newPasswordChanged("a new password 2")
        changePassword.changePassword()
        compose.onNodeWithText("Password changed").assertExists()
        changePassword.uiState.value shouldBe ChangePasswordUiState()
    }
}
