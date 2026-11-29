package dk.bjarkebjarke.tally.signin

import androidx.compose.foundation.clickable
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.session.GoogleSignIn
import dk.bjarkebjarke.tally.testing.FakeAuthentication
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakeGoogleCredentials
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * M1-134 (AUTH-01, AUTH-07): "Use email and password" opens the email screen slot, and its Back returns to sign-in.
 * The email screen itself (M1-139) is a stand-in here.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en")
class SignInFlowTest {
    @get:Rule
    val compose = createComposeRule()

    private fun show() {
        val connectivity = FakeConnectivity()
        val signIn = SignInViewModel(GoogleSignIn(connectivity, FakeGoogleCredentials(), FakeAuthentication()))
        compose.setContent {
            TallyTheme(false) {
                SignInFlow(
                    signIn = { onEmail -> SignInRoute(signIn, onEmail) },
                    emailSignIn = { onBack -> Text("Email screen", Modifier.clickable(onClick = onBack)) },
                )
            }
        }
    }

    @Test
    fun startsOnTheSignInScreen() {
        show()
        compose.onNodeWithText("Use email and password").assertExists()
        compose.onNodeWithText("Email screen").assertDoesNotExist()
    }

    @Test
    fun theEmailButtonOpensTheEmailScreenAndItsBackReturns() {
        show()
        compose.onNodeWithText("Use email and password").performClick()
        compose.onNodeWithText("Email screen").assertExists()
        compose.onNodeWithText("Use email and password").assertDoesNotExist()
        compose.onNodeWithText("Email screen").performClick()
        compose.onNodeWithText("Use email and password").assertExists()
    }
}
