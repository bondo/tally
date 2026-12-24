package dk.bjarkebjarke.tally.totp

import androidx.compose.ui.test.isRoot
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

// trace: M2-49.5.5 AUTH-09.1 AUTH-09.2
// trace: M2-140 AUTH-09.1 AUTH-09.2
// trace: M2-168 AUTH-09.2 AUTH-09.7 AUTH-09.9 AUTH-09.10
// trace: M2-218.1.1

/**
 * M2-49.5.5 goldens of wireframes 29 (the warning, a dialog: the second root) and 30 (the setup step with its QR code,
 * a wrong code and an error line) in the six cases of [GoldenCases.online] (en and da, light and dark, 200 % font).
 * M2-140 adds both steps with a missing recent sign-in and its "Sign in again", M2-168 the setup step after a start
 * over and with no authenticator app, M2-218.1.1 the too-many-attempts card.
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
        // R1-03, R2-02: both steps scroll; a tall window shows all of them.
        val height = if (case.fontScale200) "h2000dp" else "h1000dp"
        RuntimeEnvironment.setQualifiers("+${case.language}-w360dp-$height-xhdpi")
        // R1-02: the warning is a dialog window, which ignores a LocalDensity override: the system font scale applies.
        RuntimeEnvironment.setFontScale(case.fontScale)
        compose.setContent { TallyTheme(case.dark) { TotpEnrolScreen(state, {}, TotpEnrolEdits({}, {}, {}, {})) } }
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
                "SetupStartedOver" to SETUP.copy(startedOver = true),
                "SetupNoApp" to SETUP.copy(noApp = true),
                "SetupWrongCode" to SETUP.copy(code = "482100", codeWrong = true),
                "SetupError" to SETUP.copy(error = TotpEnrolError.NeedsConnection),
                "WarningSignInAgain" to TotpEnrolUiState(error = TotpEnrolError.RecentLoginRequired),
                "SetupTooManyAttempts" to SETUP.copy(error = TotpEnrolError.TooManyAttempts),
                "SetupSignInAgain" to SETUP.copy(code = "482100", error = TotpEnrolError.RecentLoginRequired),
            )

        @JvmStatic
        @Parameters(name = "{0} {2}")
        fun parameters(): List<Array<Any>> =
            STATES.flatMap { (name, state) -> GoldenCases.online.map { arrayOf(name, state, it) } }
    }
}
