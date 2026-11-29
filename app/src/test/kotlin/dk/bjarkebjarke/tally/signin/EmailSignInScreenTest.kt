package dk.bjarkebjarke.tally.signin

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import dk.bjarkebjarke.tally.BuildConfig
import dk.bjarkebjarke.tally.TallyTheme
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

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
        compose.onNode(isPasswordField).assertExists()
        compose.onNodeWithContentDescription("Show password").assertExists()
    }

    @Test
    fun theShownPasswordIsReadableAndOffersHide() {
        show(EmailSignInUiState(password = "hunter2hunter2", passwordVisible = true))
        compose.onNode(isPasswordField).assertDoesNotExist()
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
        if (BuildConfig.GOOGLE_SIGN_IN_ENABLED) {
            compose.onNodeWithText(google).assertExists()
        } else {
            compose.onNodeWithText("Wrong email or password.").assertExists()
        }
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
    }

    @Test
    fun noLiveRegionWithoutAnError() {
        show()
        compose.onAllNodes(hasLiveRegion).assertCountEquals(0)
    }
}
