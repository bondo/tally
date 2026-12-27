package dk.bjarkebjarke.tally.signin

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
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

// trace: M1-17 AUTH-06.1
// trace: M2-373.1 AUTH-06.9

/** M1-17 (AUTH-06, AUTH-10, wireframe 27): the check your email screen in English and Danish. */
@RunWith(RobolectricTestRunner::class)
class VerifyEmailScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val calls = mutableListOf<String>()
    private var shown = 0

    private fun show(state: VerifyEmailUiState = VerifyEmailUiState(email = "kim@example.com")) =
        compose.setContent {
            TallyTheme(false) {
                VerifyEmailScreen(
                    state,
                    VerifyEmailActions(
                        { calls += "continue" },
                        { calls += "again" },
                        { calls += "signout" },
                        { shown++ },
                    ),
                )
            }
        }

    @Test
    @Config(qualifiers = "en")
    fun english() {
        show()
        compose.onNodeWithText("Check your email").assertExists()
        compose.onNodeWithText("We sent a link to kim@example.com. Open it, then tap Continue.").assertExists()
        compose
            .onNodeWithText(
                "If you already have an account with this email, no new email is sent: sign in the way you created it.",
            ).assertExists()
        compose.onNodeWithText("Continue").assertHasClickAction()
        compose.onNodeWithText("Send again").assertHasClickAction()
        compose.onNodeWithText("Sign out").assertHasClickAction()
    }

    @Test
    @Config(qualifiers = "da")
    fun danish() {
        show()
        compose.onNodeWithText("Tjek din e-mail").assertExists()
        compose
            .onNodeWithText(
                "Vi har sendt et link til kim@example.com. Åbn det, og tryk så på Fortsæt.",
            ).assertExists()
        compose
            .onNodeWithText(
                "Har du allerede en konto med denne e-mail, sendes der ingen ny e-mail. " +
                    "Log ind på den måde, du oprettede kontoen.",
            ).assertExists()
        compose.onNodeWithText("Fortsæt").assertHasClickAction()
        compose.onNodeWithText("Send igen").assertHasClickAction()
        compose.onNodeWithText("Log ud").assertHasClickAction()
    }

    @Test
    @Config(qualifiers = "en")
    fun anUnsentEmailIsSaidInPlaceOfTheSentLine() {
        show(VerifyEmailUiState(email = "kim@example.com", unsentTo = "kim@example.com"))
        compose
            .onNodeWithText("The email could not be sent. Tap Send again.")
            .assert(
                SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite),
            )
        compose.onNodeWithText("We sent a link to kim@example.com. Open it, then tap Continue.").assertDoesNotExist()
        compose.onNodeWithText("Send again").assertHasClickAction()
    }

    @Test
    @Config(qualifiers = "da")
    fun anUnsentEmailIsSaidInDanish() {
        show(VerifyEmailUiState(email = "kim@example.com", unsentTo = "kim@example.com"))
        compose.onNodeWithText("E-mailen kunne ikke sendes. Tryk på Send igen.").assertExists()
    }

    @Test
    @Config(qualifiers = "en")
    fun withoutAnEmailTheBodyHasNoAddress() {
        show(VerifyEmailUiState())
        compose.onNodeWithText("We sent a link to your email. Open it, then tap Continue.").assertExists()
    }

    @Test
    @Config(qualifiers = "en")
    fun theButtonsCallTheirActions() {
        show()
        compose.onNodeWithText("Continue").performClick()
        compose.onNodeWithText("Send again").performClick()
        compose.onNodeWithText("Sign out").performClick()
        calls shouldBe listOf("continue", "again", "signout")
    }

    @Test
    @Config(qualifiers = "en")
    fun eachMessageShowsItsTextOnceAndIsSpent() {
        val texts =
            mapOf(
                VerifyEmailMessage.NotVerifiedYet to "Your email is not verified yet",
                VerifyEmailMessage.TryAgainLater to "Try again later",
                VerifyEmailMessage.SentAgain to "We sent the link again",
                VerifyEmailMessage.NeedsConnection to "This needs a connection",
                VerifyEmailMessage.Failed to "Something went wrong. Try again.",
            )
        texts.keys shouldBe VerifyEmailMessage.entries.toSet()
        var current by mutableStateOf(VerifyEmailUiState(email = "kim@example.com"))
        compose.setContent {
            TallyTheme(false) { VerifyEmailScreen(current, VerifyEmailActions({}, {}, {}, { shown++ })) }
        }
        for ((message, text) in texts) {
            shown = 0
            compose.runOnIdle { current = current.copy(message = message) }
            compose.onNodeWithText(text).assertExists()
            compose.waitForIdle()
            shown shouldBe 1
            compose.runOnIdle { current = current.copy(message = null) }
        }
    }
}
