package dk.bjarkebjarke.tally.home

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dk.bjarkebjarke.tally.HomeScreenNoOps
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.connectivity.BannerState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// trace: M2-336 LIST-01.3 LIST-01.16 SYNC-01.1

/** M2-336 (LIST-01.16): the Lists screen of a phone that has not read any lists yet. */
@RunWith(RobolectricTestRunner::class)
class HomeScreenNotOnPhoneTest {
    @get:Rule
    val compose = createComposeRule()

    private var created = 0

    private fun show() =
        compose.setContent {
            TallyTheme(false) {
                HomeScreenNoOps(
                    state = ListsUiState.Loaded(emptyList(), banner = BannerState.Offline, notOnPhone = true),
                    onCreateList = { created++ },
                )
            }
        }

    @Test
    @Config(qualifiers = "en")
    fun itSaysSoAndNotThatThereAreNoneAndCreateListWorks() {
        show()
        compose
            .onNodeWithText("No lists on this phone yet. Tally looks again when you are online.")
            .assertIsDisplayed()
        compose.onNodeWithText("No lists yet").assertDoesNotExist()
        compose.onNodeWithText("Create list").performClick()
        compose.runOnIdle { assertEquals(1, created) }
    }

    @Test
    @Config(qualifiers = "da")
    fun theMessageIsDanish() {
        show()
        compose
            .onNodeWithText("Ingen lister på denne telefon endnu. Tally ser efter igen, når du er online.")
            .assertIsDisplayed()
        compose.onNodeWithText("Ingen lister endnu").assertDoesNotExist()
    }
}
