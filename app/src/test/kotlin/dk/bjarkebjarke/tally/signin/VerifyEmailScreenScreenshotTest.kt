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

// trace: M2-140 AUTH-06.1
// trace: M2-373.1 AUTH-06.9

/** M2-140 goldens of wireframe 27, check your email, in the six cases of [GoldenCases.online]. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class VerifyEmailScreenScreenshotTest(
    private val name: String,
    private val state: VerifyEmailUiState,
    private val case: GoldenCase,
) {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun golden() {
        // The screen scrolls: at 200 % a tall window shows all three buttons.
        val height = if (case.fontScale200) "h900dp" else "h640dp"
        RuntimeEnvironment.setQualifiers("+${case.language}-w360dp-$height-xhdpi")
        RuntimeEnvironment.setFontScale(case.fontScale)
        compose.setContent { TallyTheme(case.dark) { VerifyEmailScreen(state, NoVerifyEmailActions) } }
        compose.onRoot().captureGolden(case.fileName(name))
    }

    companion object {
        private val STATES =
            mapOf(
                "VerifyEmail" to VerifyEmailUiState(email = "ann@example.com"),
                "VerifyEmailUnsent" to VerifyEmailUiState(email = "ann@example.com", unsentTo = "ann@example.com"),
            )

        @JvmStatic
        @Parameters(name = "{0} {2}")
        fun parameters(): List<Array<Any>> =
            STATES.flatMap { (name, state) -> GoldenCases.online.map { arrayOf(name, state, it) } }
    }
}
