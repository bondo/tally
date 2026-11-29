package dk.bjarkebjarke.tally.signin

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.session.GoogleSignIn
import dk.bjarkebjarke.tally.domain.session.PasswordAccount
import dk.bjarkebjarke.tally.testing.FakeAuthentication
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakeGoogleCredentials
import dk.bjarkebjarke.tally.testing.FakePasswordAuthentication
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** M1-134 (AUTH-01, AUTH-07): "Use email and password" opens the email screen, and Back returns to sign-in. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en")
class SignInFlowTest {
    @get:Rule
    val compose = createComposeRule()

    private fun show(googleEnabled: Boolean = true) {
        val connectivity = FakeConnectivity()
        val signIn = SignInViewModel(GoogleSignIn(connectivity, FakeGoogleCredentials(), FakeAuthentication()))
        val email = EmailSignInViewModel(PasswordAccount(connectivity, FakePasswordAuthentication()) { 0L })
        compose.setContent {
            TallyTheme(false) {
                SignInFlow(
                    signIn = { onEmail -> SignInRoute(signIn, onEmail) },
                    emailSignIn = { onBack ->
                        EmailSignInRoute(email, EmailSignInActions(onBack), googleEnabled = googleEnabled)
                    },
                )
            }
        }
    }

    @Test
    fun startsOnTheSignInScreen() {
        show()
        compose.onNodeWithText("Use email and password").assertExists()
        compose.onNodeWithText("Forgot password?").assertDoesNotExist()
    }

    @Test
    fun theEmailButtonOpensTheEmailScreenAndTheBackArrowReturns() {
        show()
        compose.onNodeWithText("Use email and password").performClick()
        compose.onNodeWithText("Password").assertExists()
        compose.onNodeWithText("Use email and password").assertDoesNotExist()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Use email and password").assertExists()
    }
}
