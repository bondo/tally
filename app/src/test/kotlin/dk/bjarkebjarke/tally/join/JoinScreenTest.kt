package dk.bjarkebjarke.tally.join

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dk.bjarkebjarke.tally.TallyTheme
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// trace: M1-20.3 HH-03.4 HH-03.5 HH-03.6 LANG-01.1

/** M1-20.3 (HH-03): the join screen in English and Danish. */
@RunWith(RobolectricTestRunner::class)
class JoinScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private var confirmed = 0
    private var retried = 0
    private var closed = 0

    private fun show(state: JoinUiState) =
        compose.setContent {
            TallyTheme(false) { JoinScreen(state, JoinActions({ confirmed++ }, { retried++ }, { closed++ })) }
        }

    @Test
    @Config(qualifiers = "en")
    fun englishShowsTheHouseholdNameAndJoinsOnConfirm() {
        show(JoinUiState.Open("Vestergade 12"))
        compose.onNodeWithText("You are invited to join Vestergade 12.").assertExists()
        compose.onNodeWithText("Join").performClick()
        compose.onNodeWithText("Not now").performClick()
        (confirmed to closed) shouldBe (1 to 1)
    }

    @Test
    @Config(qualifiers = "da")
    fun danishShowsTheHouseholdNameAndJoinsOnConfirm() {
        show(JoinUiState.Open("Vestergade 12"))
        compose.onNodeWithText("Du er inviteret til at deltage i Vestergade 12.").assertExists()
        compose.onNodeWithText("Deltag").performClick()
        compose.onNodeWithText("Ikke nu").performClick()
        (confirmed to closed) shouldBe (1 to 1)
    }

    @Test
    @Config(qualifiers = "en")
    fun joiningDisablesTheButtonAndAMessageShowsBelowTheName() {
        show(JoinUiState.Open("Vestergade 12", joining = true, message = JoinMessage.NeedsConnection))
        compose.onNodeWithText("Join").assertIsNotEnabled()
        compose.onNodeWithText("Joining needs a connection").assertExists()
    }

    @Test
    @Config(qualifiers = "en")
    fun anUnusableInviteSaysSoAndOffersOnlyClose() {
        show(JoinUiState.Unusable)
        compose
            .onNodeWithText(
                "This invite has expired, been used or been withdrawn. Ask for a new link.",
            ).assertExists()
        compose.onNodeWithText("Join").assertDoesNotExist()
        compose.onNodeWithText("Close").performClick()
        closed shouldBe 1
    }

    @Test
    @Config(qualifiers = "da")
    fun danishUnusableSaysSoWithoutJoin() {
        show(JoinUiState.Unusable)
        compose
            .onNodeWithText(
                "Invitationen er udløbet, brugt eller trukket tilbage. Bed om et nyt link.",
            ).assertExists()
        compose.onNodeWithText("Deltag").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "da")
    fun danishAlreadyInAHouseholdSaysLeaveItFirst() {
        show(JoinUiState.AlreadyInHousehold)
        compose
            .onNodeWithText(
                "Du er allerede med i en husstand. Forlad den først for at deltage i en anden.",
            ).assertExists()
    }

    @Test
    @Config(qualifiers = "en")
    fun alreadyInAHouseholdSaysLeaveFirst() {
        show(JoinUiState.AlreadyInHousehold)
        compose.onNodeWithText("You are already in a household. Leave it first to join another.").assertExists()
        compose.onNodeWithText("Join").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "en")
    fun offlineReadOffersTryAgainAndClose() {
        show(JoinUiState.NeedsConnection)
        compose.onNodeWithText("Joining needs a connection").assertExists()
        compose.onNodeWithText("Try again").performClick()
        compose.onNodeWithText("Close").performClick()
        (retried to closed) shouldBe (1 to 1)
    }

    @Test
    @Config(qualifiers = "en")
    fun aFailedReadSaysSoAndOffersTryAgainAndClose() {
        show(JoinUiState.Failed)
        compose.onNodeWithText("The invite could not be read").assertExists()
        compose.onNodeWithText("Try again").performClick()
        compose.onNodeWithText("Close").performClick()
        (retried to closed) shouldBe (1 to 1)
    }

    @Test
    @Config(qualifiers = "en")
    fun aFailedJoinKeepsTheNameAndJoinEnabledWithTheFailureMessage() {
        show(JoinUiState.Open("Vestergade 12", message = JoinMessage.Failed))
        compose.onNodeWithText("You are invited to join Vestergade 12.").assertExists()
        compose.onNodeWithText("Could not join. Try again.").assertExists()
        compose.onNodeWithText("Join").assertIsEnabled()
    }
}
