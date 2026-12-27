package dk.bjarkebjarke.tally.signin

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.session.SessionNote
import io.kotest.matchers.comparables.shouldBeGreaterThan
import io.kotest.matchers.comparables.shouldBeGreaterThanOrEqualTo
import io.kotest.matchers.comparables.shouldBeLessThanOrEqualTo
import io.kotest.matchers.floats.plusOrMinus
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// trace: M1-16 AUTH-01.2 AUTH-01.7
// trace: M1-130 AUTH-10.3
// trace: M2-218.1.2 SYNC-03.1
// trace: M2-373 AUTH-07.6
// trace: M2-374 AUTH-02.2 AUTH-02.3

/** M1-16 (AUTH-01, wireframe 01): the sign-in screen in English and Danish, its two buttons and its messages. */
@RunWith(RobolectricTestRunner::class)
class SignInScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private var google = 0
    private var email = 0
    private var shown = 0

    private fun show(
        state: SignInUiState = SignInUiState(),
        fontScale: Float = 1f,
        googleEnabled: Boolean = true,
        sessionEnd: SessionNote? = null,
    ) = compose.setContent {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
            TallyTheme(
                false,
            ) { SignInScreen(state, { google++ }, { email++ }, { shown++ }, Modifier, googleEnabled, sessionEnd) }
        }
    }

    @Test
    @Config(qualifiers = "en")
    fun signingInIsALineUnderTheGoogleButtonReadOut() {
        show(SignInUiState(busy = true, signingIn = true))
        val line = compose.onNodeWithText("Signing in…")
        line.assert(
            SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite),
        )
        val button = compose.onNodeWithText("Continue with Google").getUnclippedBoundsInRoot()
        val email = compose.onNodeWithText("Use email and password").getUnclippedBoundsInRoot()
        line.getUnclippedBoundsInRoot().top shouldBeGreaterThanOrEqualTo button.bottom
        line.getUnclippedBoundsInRoot().bottom shouldBeLessThanOrEqualTo email.top
    }

    @Test
    @Config(qualifiers = "da")
    fun signingInDanish() {
        show(SignInUiState(busy = true, signingIn = true))
        compose.onNodeWithText("Logger ind…").assertExists()
    }

    @Test
    @Config(qualifiers = "en")
    fun noSigningInLineWhileThePickerIsOpen() {
        show(SignInUiState(busy = true))
        compose.onNodeWithText("Signing in…").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "en")
    fun english() {
        show()
        compose.onNodeWithText("Collections and lists, shared with your household").assertExists()
        compose.onNodeWithText("Continue with Google").assertHasClickAction()
        compose.onNodeWithText("Use email and password").assertHasClickAction()
        compose
            .onNodeWithText("Your lists are kept with your account, so they follow you to a new phone.")
            .assertExists()
    }

    @Test
    @Config(qualifiers = "da")
    fun danish() {
        show()
        compose.onNodeWithText("Samlinger og lister, delt med din husstand").assertExists()
        compose.onNodeWithText("Fortsæt med Google").assertHasClickAction()
        compose.onNodeWithText("Brug e-mail og adgangskode").assertHasClickAction()
        compose
            .onNodeWithText("Dine lister gemmes med din konto, så de følger med til en ny telefon.")
            .assertExists()
    }

    @Test
    fun theButtonsCallTheirCallbacks() {
        show()
        compose.onNodeWithText("Continue with Google").performClick()
        google shouldBe 1
        email shouldBe 0
        compose.onNodeWithText("Use email and password").performClick()
        google shouldBe 1
        email shouldBe 1
    }

    @Test
    fun noMessageShowsNothingExtra() {
        show()
        compose.onNodeWithText("This needs a connection").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "en")
    fun needsConnectionIsAnAnnouncedLineAboveTheButtonsAndNoSnackbar() {
        var error = Color.Unspecified
        compose.setContent {
            TallyTheme(false) {
                error = MaterialTheme.colorScheme.error
                val state = SignInUiState(message = SignInMessage.NeedsConnection)
                SignInScreen(state, {}, {}, { shown++ }, googleEnabled = true)
            }
        }
        val line = compose.onNodeWithText("This needs a connection")
        line.assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        textStyle("This needs a connection").color shouldBe error
        val button = compose.onNodeWithText("Continue with Google").getUnclippedBoundsInRoot()
        (button.top - line.getUnclippedBoundsInRoot().bottom) shouldBeGreaterThan 0.dp
        compose.waitForIdle()
        shown shouldBe 0
    }

    /** M2-374 (flow.md 8.1, texts 3 and 4): an announced line above the buttons, beside the no-connection line. */
    @Test
    @Config(qualifiers = "en")
    fun aSessionThatEndedIsAnAnnouncedLineAboveTheButtons() {
        show(SignInUiState(message = SignInMessage.NeedsConnection), sessionEnd = SessionNote.Ended)
        val line = compose.onNodeWithText("You were signed out. Sign in again.")
        line.assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        val other = compose.onNodeWithText("This needs a connection").getUnclippedBoundsInRoot()
        (other.top - line.getUnclippedBoundsInRoot().bottom) shouldBeGreaterThan 0.dp
        val button = compose.onNodeWithText("Continue with Google").getUnclippedBoundsInRoot()
        (button.top - other.bottom) shouldBeGreaterThan 0.dp
        compose.waitForIdle()
        shown shouldBe 0
    }

    @Test
    @Config(qualifiers = "da")
    fun lostChangesAreToldOfInDanish() {
        show(sessionEnd = SessionNote.EndedUnsentLost)
        compose
            .onNodeWithText("Du er blevet logget ud. Log ind igen. Ændringer, der ikke var sendt, er gået tabt.")
            .assertExists()
    }

    @Test
    @Config(qualifiers = "en")
    fun theOtherMessagesAreStillReportedShown() {
        show(SignInUiState(message = SignInMessage.Failed))
        compose.waitUntil { shown == 1 }
    }

    @Test
    @Config(qualifiers = "da")
    fun needsConnectionInDanish() {
        show(SignInUiState(message = SignInMessage.NeedsConnection))
        compose.onNodeWithText("Det kræver internetforbindelse").assertExists()
    }

    @Test
    @Config(qualifiers = "en")
    fun noAccountMessageInEnglish() {
        show(SignInUiState(message = SignInMessage.NoAccount))
        compose.onNodeWithText("This phone has no Google account. Add one, or use email and password.").assertExists()
    }

    @Test
    @Config(qualifiers = "da")
    fun noAccountMessageInDanish() {
        show(SignInUiState(message = SignInMessage.NoAccount))
        compose
            .onNodeWithText("Der er ingen Google-konto på denne telefon. Tilføj en, eller brug e-mail og adgangskode.")
            .assertExists()
    }

    /** M1-130: the non-Gmail collision (OQ-34(a), wireframe 44). */
    @Test
    @Config(qualifiers = "en")
    fun theCollisionMessageInEnglish() {
        show(SignInUiState(message = SignInMessage.EmailHasPasswordAccount))
        compose
            .onNodeWithText("This email already has an account. Sign in with your email and password.")
            .assertExists()
    }

    @Test
    @Config(qualifiers = "da")
    fun theCollisionMessageInDanish() {
        show(SignInUiState(message = SignInMessage.EmailHasPasswordAccount))
        compose
            .onNodeWithText("Der findes allerede en konto med denne e-mail. Log ind med din e-mail og adgangskode.")
            .assertExists()
    }

    @Test
    @Config(qualifiers = "en")
    fun failedMessageInEnglish() {
        show(SignInUiState(message = SignInMessage.Failed))
        compose.onNodeWithText("Could not sign in. Try again.").assertExists()
    }

    @Test
    @Config(qualifiers = "da")
    fun failedMessageInDanish() {
        show(SignInUiState(message = SignInMessage.Failed))
        compose.onNodeWithText("Kunne ikke logge ind. Prøv igen.").assertExists()
    }

    /** R1-03: a label that wraps (Danish at 200 % font scale) stays centred in its button. */
    @Test
    fun theButtonLabelsAreCentred() {
        show()
        for (label in listOf("Continue with Google", "Use email and password")) {
            textStyle(label).textAlign shouldBe TextAlign.Center
        }
    }

    /** R1-04: wireframe 01's outlined button has a primary label; the filled one keeps its on-primary label. */
    @Test
    fun theOutlinedButtonLabelIsPrimary() {
        var primary = Color.Unspecified
        compose.setContent {
            TallyTheme(false) {
                primary = MaterialTheme.colorScheme.primary
                SignInScreen(SignInUiState(), {}, {}, {}, googleEnabled = true)
            }
        }
        textStyle("Use email and password").color shouldBe primary
    }

    /** R1-04: the mark is shown; the two buttons are one group (4 dp between their bounds), apart from the tagline. */
    @Test
    fun theMarkIsShownAndTheButtonsAreGrouped() {
        show()
        compose.onNodeWithTag(SIGN_IN_MARK_TAG).assertExists()
        val google = compose.onNodeWithText("Continue with Google").getUnclippedBoundsInRoot()
        val email = compose.onNodeWithText("Use email and password").getUnclippedBoundsInRoot()
        (email.top - google.bottom).value shouldBe 4f
        val tagline =
            compose
                .onNodeWithText(
                    "Collections and lists, shared with your household",
                ).getUnclippedBoundsInRoot()
        (google.top - tagline.bottom) shouldBeGreaterThan 12.dp
    }

    /** R2-03: at 200 % font the pills fill their touch targets, so the gap cannot come from the inset. */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun theButtonsHaveARealGapAt200PercentFontScale() {
        show(fontScale = 2f)
        val google = compose.onNodeWithText("Continue with Google").getUnclippedBoundsInRoot()
        val email = compose.onNodeWithText("Use email and password").getUnclippedBoundsInRoot()
        (email.top - google.bottom) shouldBeGreaterThan 0.dp
    }

    /** R2-02: when the label wraps (200 % font), the icon stays beside its first line, not at the pill's edge. */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "da-w360dp-h640dp-xhdpi")
    fun theIconStaysBesideTheFirstLabelLineAt200PercentFontScale() {
        show(fontScale = 2f)
        val label = "Brug e-mail og adgangskode"
        val text = compose.onNodeWithText(label, useUnmergedTree = true)
        val results = mutableListOf<TextLayoutResult>()
        text
            .fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult]
            .action
            ?.invoke(results)
        val layout = results.single()
        layout.lineCount shouldBeGreaterThan 1
        val node = text.fetchSemanticsNode().boundsInRoot
        val icon =
            compose
                .onNodeWithTag(
                    SIGN_IN_EMAIL_ICON_TAG,
                    useUnmergedTree = true,
                ).fetchSemanticsNode()
                .boundsInRoot
        val firstLineLeft = node.left + layout.getLineLeft(0)
        val firstLineTop = node.top + layout.getLineTop(0)
        val firstLineBottom = node.top + layout.getLineBottom(0)
        val tolerance = compose.density.density // 1 dp in px
        icon.left shouldBe (firstLineLeft plusOrMinus tolerance)
        val iconMiddle = (icon.top + icon.bottom) / 2
        iconMiddle shouldBeGreaterThanOrEqualTo firstLineTop
        iconMiddle shouldBeLessThanOrEqualTo firstLineBottom
    }

    @Test
    fun bothButtonsShowTheirIcon() {
        show()
        compose.onNodeWithTag(SIGN_IN_GOOGLE_ICON_TAG, useUnmergedTree = true).assertExists()
        compose.onNodeWithTag(SIGN_IN_EMAIL_ICON_TAG, useUnmergedTree = true).assertExists()
    }

    private fun textStyle(label: String): TextStyle {
        val results = mutableListOf<TextLayoutResult>()
        compose
            .onNodeWithText(label, useUnmergedTree = true)
            .fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult]
            .action
            ?.invoke(results)
        return results.single().layoutInput.style
    }

    @Test
    fun whileSigningInTheGoogleButtonIsDisabledSoItCannotBeTappedTwice() {
        show(SignInUiState(busy = true))
        compose.onNodeWithText("Continue with Google").assertIsNotEnabled()
    }

    /** M1-86 (owner decision 7110878938): switch off, the screen shows only email and password (AUTH-01). */
    @Test
    @Config(qualifiers = "en")
    fun googleOffShowsOnlyEmailInEnglish() {
        show(googleEnabled = false)
        compose.onNodeWithText("Continue with Google").assertDoesNotExist()
        compose.onNodeWithTag(SIGN_IN_GOOGLE_ICON_TAG, useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithText("Use email and password").assertHasClickAction()
        compose.onNodeWithText("Collections and lists, shared with your household").assertExists()
    }

    @Test
    @Config(qualifiers = "da")
    fun googleOffShowsOnlyEmailInDanish() {
        show(googleEnabled = false)
        compose.onNodeWithText("Fortsæt med Google").assertDoesNotExist()
        compose.onNodeWithTag(SIGN_IN_GOOGLE_ICON_TAG, useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithText("Brug e-mail og adgangskode").assertHasClickAction()
    }

    @Test
    fun googleOffKeepsTheEmailButtonWorking() {
        show(googleEnabled = false)
        compose.onNodeWithText("Use email and password").performClick()
        email shouldBe 1
        google shouldBe 0
    }

    /** The default follows the build switch, which is on in v1 (M1-154). */
    @Test
    fun theDefaultIsTheBuildSwitch() {
        compose.setContent { TallyTheme(false) { SignInScreen(SignInUiState(), {}, {}, {}) } }
        compose.onNodeWithText("Continue with Google").assertExists()
    }
}
