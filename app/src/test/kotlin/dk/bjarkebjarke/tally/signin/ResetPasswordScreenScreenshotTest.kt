package dk.bjarkebjarke.tally.signin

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

// trace: M2-140 AUTH-08.1
// trace: M2-218.1.1

/**
 * M2-140 goldens of wireframe 28, reset password: the empty form, the field error, the "sent" message and the
 * too-many-attempts card (M2-218.1.1), in the six cases of [GoldenCases.online].
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ResetPasswordScreenScreenshotTest(
    private val name: String,
    private val state: ResetPasswordUiState,
    private val case: GoldenCase,
) {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun golden() {
        RuntimeEnvironment.setQualifiers("+${case.language}-w360dp-h640dp-xhdpi")
        RuntimeEnvironment.setFontScale(case.fontScale)
        compose.setContent { TallyTheme(case.dark) { ResetPasswordScreen(state, {}, ResetPasswordEdits({}, {})) } }
        compose.onRoot().captureGolden(case.fileName("ResetPassword$name"))
    }

    companion object {
        private val STATES =
            mapOf(
                "Empty" to ResetPasswordUiState(),
                "InvalidEmail" to ResetPasswordUiState(email = "ann@", error = ResetPasswordError.InvalidEmail),
                "Sent" to ResetPasswordUiState(email = "ann@example.com", sent = true),
                "TooManyAttempts" to
                    ResetPasswordUiState(email = "ann@example.com", error = ResetPasswordError.TooManyAttempts),
            )

        @JvmStatic
        @Parameters(name = "{0} {2}")
        fun parameters(): List<Array<Any>> =
            STATES.flatMap { (name, state) -> GoldenCases.online.map { arrayOf(name, state, it) } }
    }
}
