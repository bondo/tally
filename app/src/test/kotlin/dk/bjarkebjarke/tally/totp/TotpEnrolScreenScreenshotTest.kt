package dk.bjarkebjarke.tally.totp

import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.captureGolden
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.ParameterizedRobolectricTestRunner.Parameters
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode

/** M2-49.5.2 goldens of wireframes 29 and 30: the warning and the setup step, en and da, light and dark. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TotpEnrolScreenScreenshotTest(
    private val name: String,
    private val state: TotpEnrolUiState,
    private val locale: String,
    private val dark: Boolean,
) {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun golden() {
        RuntimeEnvironment.setQualifiers("+$locale-w360dp-h640dp-xhdpi")
        compose.setContent { TallyTheme(dark) { TotpEnrolScreen(state, {}, TotpEnrolEdits({}, {}, {}, {})) } }
        val file = "TotpEnrol${name}_${locale}_${if (dark) "dark" else "light"}.png"
        // The warning is a dialog: its own window is the second root.
        if (state.step == TotpEnrolStep.Warning) {
            compose.onAllNodes(isRoot())[1].captureGolden(file)
        } else {
            compose.onRoot().captureGolden(file)
        }
    }

    companion object {
        private val SETUP =
            TotpEnrolUiState(
                step = TotpEnrolStep.Setup,
                uri = "otpauth://totp/Tally:ann@example.com?secret=JBSWY3DPEHPK3PXP&issuer=Tally",
                key = "JBSW Y3DP EHPK 3PXP",
                code = "4821",
            )
        private val STATES =
            mapOf(
                "Warning" to TotpEnrolUiState(),
                "WarningRefused" to TotpEnrolUiState(error = TotpEnrolError.EnrollmentRefused),
                "Setup" to SETUP,
                "SetupWrongCode" to SETUP.copy(codeWrong = true),
                "SetupNeedsConnection" to SETUP.copy(error = TotpEnrolError.NeedsConnection),
            )

        @JvmStatic
        @Parameters(name = "{0} {2} dark={3}")
        fun parameters(): List<Array<Any>> =
            STATES.flatMap { (name, state) ->
                listOf("en", "da").flatMap { l -> listOf(false, true).map { d -> arrayOf(name, state, l, d) } }
            }
    }
}
