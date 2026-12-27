package dk.bjarkebjarke.tally.account

import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import dk.bjarkebjarke.tally.NoOpDeleteActions
import dk.bjarkebjarke.tally.NoOpExportActions
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.account.AccountProfile
import dk.bjarkebjarke.tally.noOpAccountActions
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// trace: M2-381.1 AUTH-03.1

/** M2-381.1: the "Sign out" row says that signing out is still going on, in English and Danish. */
@RunWith(RobolectricTestRunner::class)
class SignOutStillGoingTest {
    @get:Rule
    val compose = createComposeRule()

    private fun show(state: AccountUiState) =
        compose.setContent {
            TallyTheme(false) {
                AccountScreen(
                    state,
                    noOpAccountActions(),
                    YourNameUiState(),
                    YourNameActions({}, {}, {}, {}),
                    deleteActions = NoOpDeleteActions,
                    exportActions = NoOpExportActions,
                )
            }
        }

    private val profile = AccountProfile("Sam Jensen", "sam@example.com")
    private val slow = AccountUiState(profile, signingOut = true, takingLong = true)

    private fun announced() = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)

    @Test
    @Config(qualifiers = "en")
    fun aSlowSignOutIsSaidOnItsRowInEnglish() {
        show(slow)
        compose
            .onNodeWithText("Still signing out. This can take about a minute.")
            .assertIsNotEnabled()
            .assert(announced())
        compose.onNodeWithText("Removes your lists from this phone").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "da")
    fun aSlowSignOutIsSaidOnItsRowInDanish() {
        show(slow)
        compose
            .onNodeWithText("Du bliver stadig logget ud. Det kan tage cirka et minut.")
            .assertIsNotEnabled()
        compose.onNodeWithText("Fjerner dine lister fra denne telefon").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "en")
    fun aSignOutThatJustStartedSaysNothingNew() {
        show(AccountUiState(profile, signingOut = true))
        compose
            .onNodeWithText("Removes your lists from this phone")
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.LiveRegion))
        compose.onNodeWithText("Still signing out. This can take about a minute.").assertDoesNotExist()
    }
}
