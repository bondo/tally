package dk.bjarkebjarke.tally.totp

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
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

// trace: M2-49.5.5 AUTH-09.1 AUTH-09.2

/**
 * M2-49.5.5 goldens of wireframes 29 (the warning, a dialog: the second root) and 30 (the setup step with its QR code,
 * a wrong code and an error line) in the six cases of [GoldenCases.online] (en and da, light and dark, 200 % font).
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TotpEnrolScreenScreenshotTest(
    private val name: String,
    private val state: TotpEnrolUiState,
    private val case: GoldenCase,
) {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun golden() {
        RuntimeEnvironment.setQualifiers("+${case.language}-w360dp-h640dp-xhdpi")
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = case.fontScale)) {
                TallyTheme(case.dark) { TotpEnrolScreen(state, {}, TotpEnrolEdits({}, {}, {}, {})) }
            }
        }
        // The warning is a dialog: its own window is the second root.
        val root = if (state.step == TotpEnrolStep.Warning) compose.onAllNodes(isRoot())[1] else compose.onRoot()
        root.captureGolden(case.fileName("TotpEnrol$name"))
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
                "Setup" to SETUP,
                "SetupWrongCode" to SETUP.copy(code = "482100", codeWrong = true),
                "SetupError" to SETUP.copy(error = TotpEnrolError.NeedsConnection),
            )

        @JvmStatic
        @Parameters(name = "{0} {2}")
        fun parameters(): List<Array<Any>> =
            STATES.flatMap { (name, state) -> GoldenCases.online.map { arrayOf(name, state, it) } }
    }
}
