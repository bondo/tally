package dk.bjarkebjarke.tally.signin

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import dk.bjarkebjarke.tally.GoldenCase
import dk.bjarkebjarke.tally.GoldenCases
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.captureGolden
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.ParameterizedRobolectricTestRunner.Parameters
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode

// trace: M2-373 AUTH-07.6

/** M2-373 goldens of "Signing in…" on Sign-in and Email sign-in, in the six cases of [GoldenCases.online]. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SigningInScreenshotTest(
    private val name: String,
    private val screen: @Composable () -> Unit,
    private val case: GoldenCase,
) {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun golden() {
        RuntimeEnvironment.setQualifiers("+${case.language}-w360dp-h640dp-xhdpi")
        RuntimeEnvironment.setFontScale(case.fontScale)
        compose.setContent { TallyTheme(case.dark) { screen() } }
        compose.onRoot().captureGolden(case.fileName(name))
    }

    companion object {
        private val SCREENS =
            mapOf<String, @Composable () -> Unit>(
                "SignInSigningIn" to {
                    SignInScreen(SignInUiState(busy = true, signingIn = true), {}, {}, {}, googleEnabled = true)
                },
                "EmailSignInSigningIn" to {
                    EmailSignInScreen(
                        EmailSignInUiState(email = "sam@example.com", password = "secret", busy = true),
                        EmailSignInActions({}, {}, {}),
                        EmailSignInEdits({}, {}, {}, {}),
                        googleEnabled = true,
                    )
                },
            )

        @JvmStatic
        @Parameters(name = "{0} {2}")
        fun parameters(): List<Array<Any>> =
            SCREENS.flatMap { (name, screen) -> GoldenCases.online.map { arrayOf<Any>(name, screen, it) } }
    }
}
