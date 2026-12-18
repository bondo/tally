package dk.bjarkebjarke.tally.update

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dk.bjarkebjarke.tally.TallyTheme
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

// trace: M1-27 START-01.1
// trace: M1-216 START-01.1

/** M1-27 (START-01, wireframe 41): the full-screen "Update the app", in English and Danish. */
@RunWith(RobolectricTestRunner::class)
class UpdateScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val opened = mutableListOf<String>()
    private var uriHandler: UriHandler =
        object : UriHandler {
            override fun openUri(uri: String) {
                opened += uri
            }
        }

    private fun show() =
        compose.setContent {
            CompositionLocalProvider(LocalUriHandler provides uriHandler) { TallyTheme(false) { UpdateScreen() } }
        }

    /** Wireframe 41 and decision 7243432828 item 1: the same Overhang mark as the sign-in screen, above the title. */
    @Test
    @Config(qualifiers = "en")
    fun theOverhangMarkIsShown() {
        show()
        compose.onNodeWithTag(UPDATE_MARK_TAG).assertExists()
    }

    /** M1-27.1 (#345), wireframe 41: the download icon leads the button label. */
    @Test
    @Config(qualifiers = "en")
    fun theButtonHasTheDownloadIcon() {
        show()
        compose.onNodeWithTag(UPDATE_BUTTON_ICON_TAG, useUnmergedTree = true).assertExists()
    }

    @Test
    @Config(qualifiers = "en")
    fun english() {
        show()
        compose.onNodeWithText("Update the app").assertExists()
        compose
            .onNodeWithText(
                "This version of Tally is too old to work. Get the new version, then open it.",
            ).assertExists()
        compose.onNodeWithText("Opens Tally on Google Play.").assertExists()
        compose.onNodeWithText("Get the update").assertHasClickAction()
    }

    @Test
    @Config(qualifiers = "da")
    fun danish() {
        show()
        compose.onNodeWithText("Opdater appen").assertExists()
        compose
            .onNodeWithText(
                "Denne version af Tally er for gammel til at virke. Hent den nye version, og åbn den.",
            ).assertExists()
        compose.onNodeWithText("Åbner Tally på Google Play.").assertExists()
        compose.onNodeWithText("Hent opdateringen").assertHasClickAction()
    }

    /** M1-216: the button opens Tally on Google Play through the market link. */
    @Test
    @Config(qualifiers = "en")
    fun theButtonOpensTheMarketLink() {
        show()
        opened shouldBe emptyList()
        compose.onNodeWithText("Get the update").performClick()
        opened shouldBe listOf(MARKET_URL)
        MARKET_URL shouldBe "market://details?id=dk.bjarkebjarke.tally"
    }

    /** M1-216: when no app handles the market link the handler throws, and the https Play URL is tried next. */
    @Test
    @Config(qualifiers = "en")
    fun theHttpsPlayUrlIsTheFallbackWhenNoStoreHandlesTheMarketLink() {
        val tried = mutableListOf<String>()
        uriHandler =
            object : UriHandler {
                override fun openUri(uri: String) {
                    tried += uri
                    require(!uri.startsWith("market:")) { "No activity found" }
                    opened += uri
                }
            }
        show()
        compose.onNodeWithText("Get the update").performClick()
        tried shouldBe listOf(MARKET_URL, PLAY_URL)
        opened shouldBe listOf(PLAY_URL)
        PLAY_URL shouldBe "https://play.google.com/store/apps/details?id=dk.bjarkebjarke.tally"
    }

    /** M1-216: GitHub Releases is gone from the screen (the APK drop). */
    @Test
    fun noGithubLinkIsLeftInTheScreen() {
        File("src/main/kotlin/dk/bjarkebjarke/tally/update/UpdateScreen.kt").readText().contains("github.com") shouldBe
            false
    }

    /** R1-03: with no browser the handler throws IllegalArgumentException; the screen stays up instead of crashing. */
    @Test
    @Config(qualifiers = "en")
    fun noAppToOpenTheLinkDoesNotCrash() {
        uriHandler =
            object : UriHandler {
                override fun openUri(uri: String): Unit = throw IllegalArgumentException("No activity found")
            }
        show()
        compose.onNodeWithText("Get the update").performClick()
        compose.onNodeWithText("Update the app").assertExists()
    }
}
