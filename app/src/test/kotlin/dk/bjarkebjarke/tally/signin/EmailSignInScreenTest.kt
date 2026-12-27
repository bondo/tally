package dk.bjarkebjarke.tally.signin

import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Dp
import dk.bjarkebjarke.tally.Spacing
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.drawnText
import io.kotest.matchers.comparables.shouldBeGreaterThanOrEqualTo
import io.kotest.matchers.floats.plusOrMinus
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// trace: M1-134 AUTH-07.2 AUTH-07.3 AUTH-07.4

/** M1-134 (AUTH-07, AUTH-10, wireframes 24 and 25): the email sign-in screen in English and Danish. */
@RunWith(RobolectricTestRunner::class)
class EmailSignInScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private var back = 0
    private var forgot = 0
    private var create = 0
    private var signedIn = 0
    private var toggled = 0
    private val emails = mutableListOf<String>()
    private val passwords = mutableListOf<String>()
    private val isPasswordField = SemanticsMatcher.keyIsDefined(SemanticsProperties.Password)

    private fun show(
        state: EmailSignInUiState = EmailSignInUiState(),
        googleEnabled: Boolean = true,
        links: Boolean = true,
    ) = compose.setContent {
        TallyTheme(false) {
            EmailSignInScreen(
                state,
                EmailSignInActions(
                    { back++ },
                    if (links) ({ forgot++ }) else null,
                    if (links) ({ create++ }) else null,
                ),
                EmailSignInEdits({ emails += it }, { passwords += it }, { toggled++ }, { signedIn++ }),
                googleEnabled = googleEnabled,
            )
        }
    }

    @Test
    @Config(qualifiers = "en")
    fun english() {
        show()
        compose.onNodeWithText("Email").assertExists()
        compose.onNodeWithText("Password").assertExists()
        compose.onNodeWithText("Forgot password?").assertHasClickAction()
        compose.onNodeWithText("No account yet?").assertExists()
        compose.onNodeWithText("Create account").assertHasClickAction()
        compose.onNodeWithContentDescription("Show password").assertHasClickAction()
    }

    @Test
    @Config(qualifiers = "da")
    fun danish() {
        show()
        compose.onNodeWithText("E-mail").assertExists()
        compose.onNodeWithText("Adgangskode").assertExists()
        compose.onNodeWithText("Glemt adgangskode?").assertHasClickAction()
        compose.onNodeWithText("Har du ingen konto?").assertExists()
        compose.onNodeWithText("Opret konto").assertHasClickAction()
        compose.onNodeWithContentDescription("Vis adgangskode").assertHasClickAction()
    }

    @Test
    fun theButtonsAndFieldsCallTheirCallbacks() {
        show()
        compose.onAllNodes(hasSetTextAction())[0].performTextInput("a")
        compose.onAllNodes(hasSetTextAction())[1].performTextInput("b")
        compose.onNodeWithContentDescription("Show password").performClick()
        compose.onNodeWithText("Forgot password?").performClick()
        compose.onNodeWithText("Create account").performClick()
        compose.onNodeWithContentDescription("Back").performClick()
        emails.first() shouldBe "a"
        passwords.first() shouldBe "b"
        listOf(toggled, forgot, create, back) shouldBe listOf(1, 1, 1, 1)
    }

    @Test
    fun theLinksAreHiddenWithoutTheirScreens() {
        show(links = false)
        compose.onNodeWithText("Forgot password?").assertDoesNotExist()
        compose.onNodeWithText("Create account").assertDoesNotExist()
    }

    @Test
    fun theHiddenPasswordIsMaskedAndTheShownOneIsNot() {
        show(EmailSignInUiState(password = "hunter2hunter2"))
        compose.onNode(isPasswordField).drawnText() shouldBe "\u2022".repeat("hunter2hunter2".length)
        compose.onNodeWithContentDescription("Show password").assertExists()
    }

    @Test
    fun theShownPasswordIsReadableAndOffersHide() {
        show(EmailSignInUiState(password = "hunter2hunter2", passwordVisible = true))
        // OutlinedSecureTextField keeps the password flag while the text shows.
        compose.onNode(isPasswordField).drawnText() shouldBe "hunter2hunter2"
        compose.onNodeWithContentDescription("Hide password").assertExists()
    }

    @Test
    @Config(qualifiers = "en")
    fun wrongCredentialsNameGoogleWhileItIsOn() {
        show(EmailSignInUiState(error = EmailSignInError.WrongEmailOrPassword), googleEnabled = true)
        compose
            .onNodeWithText("Wrong email or password. If you signed up with Google, use Continue with Google.")
            .assertExists()
    }

    @Test
    @Config(qualifiers = "da")
    fun wrongCredentialsNameGoogleWhileItIsOnDanish() {
        show(EmailSignInUiState(error = EmailSignInError.WrongEmailOrPassword), googleEnabled = true)
        compose
            .onNodeWithText(
                "Forkert e-mail eller adgangskode. Hvis du oprettede dig med Google, så brug Fortsæt med Google.",
            ).assertExists()
    }

    @Test
    @Config(qualifiers = "en")
    fun wrongCredentialsDropTheGoogleSentenceWhileItIsOff() {
        show(EmailSignInUiState(error = EmailSignInError.WrongEmailOrPassword), googleEnabled = false)
        compose.onNodeWithText("Wrong email or password.").assertExists()
    }

    @Test
    @Config(qualifiers = "da")
    fun wrongCredentialsDropTheGoogleSentenceWhileItIsOffDanish() {
        show(EmailSignInUiState(error = EmailSignInError.WrongEmailOrPassword), googleEnabled = false)
        compose.onNodeWithText("Forkert e-mail eller adgangskode.").assertExists()
    }

    @Test
    @Config(qualifiers = "en")
    fun theGoogleSentenceFollowsTheBuildSwitchByDefault() {
        compose.setContent {
            TallyTheme(false) {
                EmailSignInScreen(
                    EmailSignInUiState(error = EmailSignInError.WrongEmailOrPassword),
                    EmailSignInActions({}),
                    EmailSignInEdits({}, {}, {}, {}),
                )
            }
        }
        val google = "Wrong email or password. If you signed up with Google, use Continue with Google."
        compose.onNodeWithText(google).assertExists()
    }

    @Test
    @Config(qualifiers = "en")
    fun tooManyAttemptsReplacesTheErrorAndDisablesSignIn() {
        show(EmailSignInUiState(error = EmailSignInError.TooManyAttempts))
        compose.onNodeWithText("Too many attempts, try again later").assertExists()
        compose.onNodeWithText("Wrong email or password.", substring = true).assertDoesNotExist()
        compose.onNodeWithTag(SIGN_IN_BUTTON_TAG).assertIsNotEnabled()
    }

    @Test
    @Config(qualifiers = "da")
    fun tooManyAttemptsDanish() {
        show(EmailSignInUiState(error = EmailSignInError.TooManyAttempts))
        compose.onNodeWithText("For mange forsøg. Prøv igen senere").assertExists()
    }

    @Test
    @Config(qualifiers = "en")
    fun aFailedSignInSaysSo() {
        show(EmailSignInUiState(error = EmailSignInError.Failed))
        compose.onNodeWithText("Could not sign in. Try again.").assertExists()
    }

    @Test
    @Config(qualifiers = "da")
    fun aFailedSignInSaysSoDanish() {
        show(EmailSignInUiState(error = EmailSignInError.Failed))
        compose.onNodeWithText("Kunne ikke logge ind. Prøv igen.").assertExists()
    }

    @Test
    @Config(qualifiers = "en")
    fun noConnectionSaysThisNeedsOne() {
        show(EmailSignInUiState(error = EmailSignInError.NeedsConnection))
        compose.onNodeWithText("This needs a connection").assertExists()
    }

    @Test
    fun signInIsEnabledAndCallsBackUnlessBusyOrBlocked() {
        show()
        compose.onNodeWithTag(SIGN_IN_BUTTON_TAG).assertIsEnabled().performClick()
        signedIn shouldBe 1
    }

    // trace: M2-373 AUTH-07.6
    @Test
    @Config(qualifiers = "en")
    fun signingInIsALineUnderTheButtonReadOut() {
        show(EmailSignInUiState(busy = true))
        val line = compose.onNodeWithText("Signing in…")
        line.assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        val button = compose.onNodeWithTag(SIGN_IN_BUTTON_TAG).getUnclippedBoundsInRoot()
        line.getUnclippedBoundsInRoot().top shouldBeGreaterThanOrEqualTo button.bottom
    }

    @Test
    @Config(qualifiers = "da")
    fun signingInDanish() {
        show(EmailSignInUiState(busy = true))
        compose.onNodeWithText("Logger ind…").assertExists()
    }

    @Test
    @Config(qualifiers = "en")
    fun noSigningInLineWithAnError() {
        show(EmailSignInUiState(error = EmailSignInError.Failed))
        compose.onNodeWithText("Signing in…").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "en")
    fun noSigningInLineBeforeTheTap() {
        show(EmailSignInUiState())
        compose.onNodeWithText("Signing in…").assertDoesNotExist()
    }

    @Test
    fun signInWaitsWhileBusy() {
        show(EmailSignInUiState(busy = true))
        compose.onNodeWithTag(SIGN_IN_BUTTON_TAG).assertIsNotEnabled()
    }

    // see #446: TalkBack announces a new error or the too-many-attempts card.
    private val hasLiveRegion = SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion)

    @Test
    @Config(qualifiers = "en")
    fun theErrorTextIsAPoliteLiveRegion() {
        show(EmailSignInUiState(error = EmailSignInError.NeedsConnection))
        compose.onNodeWithText("This needs a connection").assert(hasLiveRegion)
        compose.onAllNodes(hasLiveRegion).assertCountEquals(1)
    }

    @Test
    @Config(qualifiers = "en")
    fun theTooManyAttemptsCardIsAPoliteLiveRegion() {
        show(EmailSignInUiState(error = EmailSignInError.TooManyAttempts))
        compose.onAllNodes(hasLiveRegion).assertCountEquals(1)
        // R1-02: the region is on the card that holds the text, not on the decorative icon.
        compose
            .onNode(hasLiveRegion and hasAnyDescendant(hasText("Too many attempts, try again later")))
            .assertExists()
    }

    // R1-01: wireframes 24 and 25 centre the links under the button and inset the error to the field text.
    @Test
    @Config(qualifiers = "en-w360dp-h640dp")
    fun theLinksAreCentred() {
        show()
        val root = compose.onRoot().getBoundsInRoot()
        val forgot = compose.onNodeWithText("Forgot password?").getBoundsInRoot()
        val first = compose.onNodeWithText("No account yet?").getBoundsInRoot()
        val last = compose.onNodeWithText("Create account").getBoundsInRoot()
        centre(forgot.left, forgot.right) shouldBe (centre(root.left, root.right) plusOrMinus TOLERANCE)
        centre(first.left, last.right) shouldBe (centre(root.left, root.right) plusOrMinus TOLERANCE)
    }

    @Test
    @Config(qualifiers = "en-w360dp-h640dp")
    fun theErrorLineIsInsetToTheFieldText() {
        show(EmailSignInUiState(error = EmailSignInError.NeedsConnection))
        val field = compose.onAllNodes(isPasswordField).onFirst().getBoundsInRoot()
        val error = compose.onNodeWithText("This needs a connection").getBoundsInRoot()
        error.left.value shouldBe ((field.left + Spacing.l).value plusOrMinus TOLERANCE)
    }

    private fun centre(
        left: Dp,
        right: Dp,
    ): Float = (left + right).value / 2

    @Test
    fun noLiveRegionWithoutAnError() {
        show()
        compose.onAllNodes(hasLiveRegion).assertCountEquals(0)
    }

    private fun SemanticsNodeInteraction.errorText(): String? =
        fetchSemanticsNode().config.getOrNull(SemanticsProperties.Error)

    // M1-197: TalkBack says the field's error semantics, so it carries the visible message, not "Invalid input".
    @Test
    @Config(qualifiers = "en")
    fun theWrongPasswordFieldsErrorSemanticsCarriesTheVisibleMessage() {
        show(EmailSignInUiState(error = EmailSignInError.WrongEmailOrPassword), googleEnabled = false)
        val fields = compose.onAllNodes(hasSetTextAction())
        fields[0].errorText() shouldBe null
        fields[1].errorText() shouldBe "Wrong email or password."
    }

    @Test
    @Config(qualifiers = "en")
    fun theGoogleHintIsInTheErrorSemanticsToo() {
        show(EmailSignInUiState(error = EmailSignInError.WrongEmailOrPassword), googleEnabled = true)
        compose.onAllNodes(hasSetTextAction())[1].errorText() shouldBe
            "Wrong email or password. If you signed up with Google, use Continue with Google."
    }

    @Test
    @Config(qualifiers = "en")
    fun noErrorLeavesTheFieldsWithoutErrorSemantics() {
        show()
        compose.onAllNodes(hasSetTextAction())[1].errorText() shouldBe null
    }

    @Test
    @Config(qualifiers = "en")
    fun aConnectionErrorLeavesTheFieldsWithoutErrorSemantics() {
        show(EmailSignInUiState(error = EmailSignInError.NeedsConnection))
        compose.onAllNodes(hasSetTextAction())[1].errorText() shouldBe null
    }

    private companion object {
        const val TOLERANCE = 1f
    }
}
