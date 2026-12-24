package dk.bjarkebjarke.tally.secondfactor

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

// trace: M2-49.5.6 AUTH-09.3 AUTH-04.4
// trace: M2-218.1.1

/**
 * M2-49.5.6 goldens of wireframe 31, the code screen (empty, a wrong code, an error line, the
 * too-many-attempts card) in the six cases of
 * [GoldenCases.online] (en and da, light and dark, 200 % font).
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SecondFactorScreenScreenshotTest(
    private val name: String,
    private val state: SecondFactorUiState,
    private val case: GoldenCase,
) {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun golden() {
        val height = if (case.fontScale200) "h900dp" else "h640dp"
        RuntimeEnvironment.setQualifiers("+${case.language}-w360dp-$height-xhdpi")
        RuntimeEnvironment.setFontScale(case.fontScale)
        compose.setContent { TallyTheme(case.dark) { SecondFactorScreen(state, {}, {}, {}) } }
        compose.onRoot().captureGolden(case.fileName("SecondFactor$name"))
    }

    companion object {
        private val STATES =
            mapOf(
                "Empty" to SecondFactorUiState(),
                "WrongCode" to SecondFactorUiState(code = "482100", codeWrong = true),
                "Error" to SecondFactorUiState(code = "482193", error = SecondFactorError.NeedsConnection),
                "TooManyAttempts" to
                    SecondFactorUiState(code = "482193", error = SecondFactorError.TooManyAttempts),
            )

        @JvmStatic
        @Parameters(name = "{0} {2}")
        fun parameters(): List<Array<Any>> =
            STATES.flatMap { (name, state) -> GoldenCases.online.map { arrayOf(name, state, it) } }
    }
}
