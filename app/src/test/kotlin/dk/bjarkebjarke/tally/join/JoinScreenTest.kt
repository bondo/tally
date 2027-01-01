package dk.bjarkebjarke.tally.join

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import dk.bjarkebjarke.tally.TallyTheme
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// trace: M1-20.3 HH-03.4 HH-03.5 HH-03.6 LANG-01.1
// trace: M2-131 HH-03.4 HH-03.5 HH-03.6

/** M1-20.3 and M2-131 (HH-03, wireframes 16 and 17): the join screen in English and Danish. */
@RunWith(RobolectricTestRunner::class)
class JoinScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private var confirmed = 0
    private var retried = 0
    private var closed = 0

    private var errorColour = Color.Unspecified

    private fun show(state: JoinUiState) =
        compose.setContent {
            TallyTheme(false) {
                errorColour = MaterialTheme.colorScheme.error
                JoinScreen(state, JoinActions({ confirmed++ }, { retried++ }, { closed++ }))
            }
        }

    private fun text(value: String) = compose.onNodeWithText(value)

    private fun close(description: String = "Close") = compose.onNodeWithContentDescription(description)

    private val announced = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)

    private fun colourOf(value: String): Color {
        val layouts = mutableListOf<TextLayoutResult>()
        text(value).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        return layouts
            .single()
            .layoutInput.style.color
    }

    @Test
    @Config(qualifiers = "en")
    fun englishShowsTheHouseholdNameAsHeadlineAndJoinsOnConfirm() {
        show(JoinUiState.Open("Vestergade 12"))
        text("You are invited to join").assertExists()
        text("Vestergade 12").assert(isHeading())
        text(
            "You will see the lists shared with this household. Your own lists stay private until you share them.",
        ).assertExists()
        text("Join household").performClick()
        text("Not now").performClick()
        close().performClick()
        (confirmed to closed) shouldBe (1 to 2)
    }

    @Test
    @Config(qualifiers = "da")
    fun danishShowsTheHouseholdNameAndJoinsOnConfirm() {
        show(JoinUiState.Open("Vestergade 12"))
        text("Du er inviteret til at blive medlem af").assertExists()
        text("Vestergade 12").assert(isHeading())
        text(
            "Du vil kunne se de lister, der er delt med husstanden. " +
                "Dine egne lister forbliver private, indtil du deler dem.",
        ).assertExists()
        text("Bliv medlem").performClick()
        text("Ikke nu").performClick()
        close("Luk").performClick()
        (confirmed to closed) shouldBe (1 to 2)
    }

    @Test
    @Config(qualifiers = "en")
    fun joiningDisablesTheButtonAndTheMessageIsInTheErrorColour() {
        show(JoinUiState.Open("Vestergade 12", joining = true, message = JoinMessage.NeedsConnection))
        text("Join household").assertIsNotEnabled()
        colourOf("Joining needs a connection") shouldBe errorColour
        colourOf("You are invited to join") shouldNotBe errorColour
    }

    @Test
    @Config(qualifiers = "en")
    fun aFailedJoinKeepsTheNameAndJoinEnabledWithTheFailureInTheErrorColour() {
        show(JoinUiState.Open("Vestergade 12", message = JoinMessage.Failed))
        text("Vestergade 12").assertExists()
        colourOf("Could not join. Try again.") shouldBe errorColour
        text("Join household").assertIsEnabled()
    }

    // trace: M2-372.1.2.1
    @Test
    @Config(qualifiers = "en")
    fun aJoinOnAFullPhoneSaysSoWithJoinEnabled() {
        show(JoinUiState.Open("Vestergade 12", message = JoinMessage.OutOfStorage))
        text("Your phone is out of storage. The change was not saved.").assert(announced)
        text("Join household").assertIsEnabled()
    }

    // trace: M2-372.1.2.1
    @Test
    @Config(qualifiers = "da")
    fun danishAJoinOnAFullPhoneSaysSo() {
        show(JoinUiState.Open("Vestergade 12", message = JoinMessage.OutOfStorage))
        text("Din telefon har ikke mere lagerplads. Ændringen blev ikke gemt.").assertExists()
    }

    @Test
    @Config(qualifiers = "en")
    fun anUnusableInviteHasItsOwnHeadlineAndLeadsToTheLists() {
        show(JoinUiState.Unusable)
        text("This invite link no longer works").assert(isHeading())
        text("It has expired, was already used or was revoked. Ask someone in the household for a new link.")
            .assert(announced)
        text("This invite link no longer works").assert(announced)
        text("Join household").assertDoesNotExist()
        text("Not now").assertDoesNotExist()
        text("Go to my lists").performClick()
        close().performClick()
        closed shouldBe 2
    }

    @Test
    @Config(qualifiers = "da")
    fun danishUnusableSaysSoWithoutJoin() {
        show(JoinUiState.Unusable)
        text("Dette invitationslink virker ikke længere").assertExists()
        text("Det er udløbet, allerede brugt eller tilbagekaldt. Bed en i husstanden om et nyt link.")
            .assertExists()
        text("Gå til mine lister").assertExists()
        text("Bliv medlem").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "da")
    fun danishAlreadyInAHouseholdSaysLeaveItFirst() {
        show(JoinUiState.AlreadyInHousehold)
        text("Du er allerede med i en husstand").assert(isHeading())
        text("Forlad den først for at blive medlem af en anden.").assertExists()
        text("Gå til mine lister").assertExists()
    }

    @Test
    @Config(qualifiers = "en")
    fun alreadyInAHouseholdSaysLeaveFirst() {
        show(JoinUiState.AlreadyInHousehold)
        text("You are already in a household").assert(isHeading())
        text("Leave it first to join another.").assert(announced)
        text("Join household").assertDoesNotExist()
        text("Go to my lists").performClick()
        closed shouldBe 1
    }

    // trace: M2-316
    @Test
    @Config(qualifiers = "en")
    fun theLinkOfMyOwnHouseholdSaysIAmAMemberAndLeadsToTheLists() {
        show(JoinUiState.OwnHousehold)
        text("You are already a member of this household").assert(isHeading()).assert(announced)
        text("Leave it first to join another.").assertDoesNotExist()
        text("Join household").assertDoesNotExist()
        text("Go to my lists").performClick()
        closed shouldBe 1
    }

    // trace: M2-316
    @Test
    @Config(qualifiers = "da")
    fun danishTheLinkOfMyOwnHouseholdSaysIAmAMember() {
        show(JoinUiState.OwnHousehold)
        text("Du er allerede medlem af denne husstand").assert(isHeading())
        text("Forlad den først for at blive medlem af en anden.").assertDoesNotExist()
        text("Gå til mine lister").assertExists()
    }

    @Test
    @Config(qualifiers = "en")
    fun offlineReadOffersTryAgainAndAWayOut() {
        show(JoinUiState.NeedsConnection)
        text("Joining needs a connection").assert(isHeading())
        text("Try again").performClick()
        text("Go to my lists").performClick()
        close().performClick()
        (retried to closed) shouldBe (1 to 2)
    }

    @Test
    @Config(qualifiers = "en")
    fun aFailedReadSaysSoAndOffersTryAgainAndAWayOut() {
        show(JoinUiState.Failed)
        text("The invite could not be read").assert(isHeading())
        text("Try again").performClick()
        text("Go to my lists").performClick()
        (retried to closed) shouldBe (1 to 1)
    }

    @Test
    @Config(qualifiers = "en")
    fun loadingShowsNoChoiceButCanBeClosed() {
        show(JoinUiState.Loading)
        text("Join household").assertDoesNotExist()
        text("Go to my lists").assertDoesNotExist()
        close().performClick()
        closed shouldBe 1
    }

    @Test
    @Config(qualifiers = "da-w320dp-h480dp")
    fun onASmallScreenWithLargeTextEveryButtonCanBeScrolledTo() {
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 2f)) {
                TallyTheme(false) {
                    JoinScreen(JoinUiState.Open("Vestergade 12"), JoinActions({ confirmed++ }, {}, { closed++ }))
                }
            }
        }
        text("Bliv medlem").performScrollTo().assertIsDisplayed().performClick()
        text("Ikke nu").performScrollTo().assertIsDisplayed()
        close("Luk").assertIsDisplayed()
        confirmed shouldBe 1
    }
}
