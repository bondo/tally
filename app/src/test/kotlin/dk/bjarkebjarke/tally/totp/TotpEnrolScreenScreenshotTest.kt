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

// trace: M2-49.5.5 AUTH-09.1 AUTH-09.2

/**
 * M2-49.5.5 goldens of wireframes 29 (the warning, a dialog: the second root) and 30 (the setup step with its QR code,
 * a wrong code and an error line), light and dark in en and da.
 */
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
        val theme = if (dark) "dark" else "light"
        // The warning is a dialog: its own window is the second root.
        val root = if (state.step == TotpEnrolStep.Warning) compose.onAllNodes(isRoot())[1] else compose.onRoot()
        root.captureGolden("TotpEnrol${name}_${locale}_$theme.png")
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
                "WarningError" to TotpEnrolUiState(error = TotpEnrolError.RecentLoginRequired),
                "Setup" to SETUP,
                "SetupWrongCode" to SETUP.copy(code = "482100", codeWrong = true),
                "SetupError" to SETUP.copy(error = TotpEnrolError.NeedsConnection),
            )

        @JvmStatic
        @Parameters(name = "{0} {2} dark={3}")
        fun parameters(): List<Array<Any>> =
            STATES.flatMap { (name, state) ->
                listOf("en", "da").flatMap { l -> listOf(false, true).map { d -> arrayOf(name, state, l, d) } }
            }
    }
}
