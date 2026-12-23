package dk.bjarkebjarke.tally.account

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import dk.bjarkebjarke.tally.NoOpDeleteActions
import dk.bjarkebjarke.tally.NoOpExportActions
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.account.AccountProfile
import dk.bjarkebjarke.tally.noOpAccountActions
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * M1-32.6.1: the password prompt over the Account screen once never finished composing at Danish 200 % font (its
 * field label did not fit the dialog), which only showed under native graphics: it must compose and settle.
 * A regression shows as a run that never ends (the unit job's own time limit), not as a failed assertion.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DeleteAccountDialogsFontScaleTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    @Config(qualifiers = "da-w360dp-h640dp-xhdpi")
    fun thePasswordPromptComposesAtDanish200PercentFontScale() {
        RuntimeEnvironment.setFontScale(2f)
        compose.setContent {
            TallyTheme(false) {
                AccountScreen(
                    AccountUiState(AccountProfile("Sam Jensen", "sam@example.com", hasPassword = true)),
                    noOpAccountActions(),
                    YourNameUiState("Sam Jensen"),
                    YourNameActions({}, {}, {}, {}),
                    deleting =
                        DeleteAccountUiState(
                            step = DeleteAccountStep.Password,
                            password = "hunter2",
                            passwordWrong = true,
                        ),
                    deleteActions = NoOpDeleteActions,
                    exportActions = NoOpExportActions,
                )
            }
        }
        compose.onNodeWithContentDescription("Nuværende adgangskode").assertExists()
    }

    @Test
    @Config(qualifiers = "da-w360dp-h640dp-xhdpi")
    fun theFailedPasswordPromptOverAccountShowsItsLastLineAtDanish200PercentFontScale() {
        RuntimeEnvironment.setFontScale(2f)
        compose.setContent {
            TallyTheme(false) {
                AccountScreen(
                    AccountUiState(AccountProfile("Sam Jensen", "sam@example.com", hasPassword = true)),
                    noOpAccountActions(),
                    YourNameUiState("Sam Jensen"),
                    YourNameActions({}, {}, {}, {}),
                    deleting =
                        DeleteAccountUiState(
                            step = DeleteAccountStep.Password,
                            password = "hunter2",
                            error = DeleteAccountError.Failed,
                            finishesAtNextStart = true,
                        ),
                    deleteActions = NoOpDeleteActions,
                    exportActions = NoOpExportActions,
                )
            }
        }
        compose
            .onNodeWithText("Sletningen bliver færdig, næste gang du åbner Tally.")
            .performScrollTo()
            .assertIsDisplayed()
    }
}
