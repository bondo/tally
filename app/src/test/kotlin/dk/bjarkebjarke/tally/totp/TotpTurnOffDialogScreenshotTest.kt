package dk.bjarkebjarke.tally.totp

import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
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

// trace: M2-140 AUTH-09.4

/**
 * M2-140 goldens of the turn-off question (AUTH-09.4) and of its missing recent sign-in, with "Sign in again", in the
 * six cases of [GoldenCases.online].
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TotpTurnOffDialogScreenshotTest(
    private val name: String,
    private val state: TotpTurnOffUiState,
    private val case: GoldenCase,
) {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun golden() {
        // As TotpEnrolScreenScreenshotTest: the text scrolls, and at 200 % a tall window shows all of it.
        val height = if (case.fontScale200) "h900dp" else "h640dp"
        RuntimeEnvironment.setQualifiers("+${case.language}-w360dp-$height-xhdpi")
        // A dialog is its own window, which ignores a LocalDensity override: the system font scale applies.
        RuntimeEnvironment.setFontScale(case.fontScale)
        compose.setContent { TallyTheme(case.dark) { TotpTurnOffDialog(state, {}, {}, {}) } }
        // Two roots: the host, then the dialog's own window; the golden is the dialog.
        compose.onAllNodes(isRoot())[1].captureGolden(case.fileName("TotpTurnOff$name"))
    }

    companion object {
        private val STATES =
            mapOf(
                "Question" to TotpTurnOffUiState(offered = true, on = true),
                "SignInAgain" to
                    TotpTurnOffUiState(offered = true, on = true, error = TotpTurnOffError.RecentLoginRequired),
            )

        @JvmStatic
        @Parameters(name = "{0} {2}")
        fun parameters(): List<Array<Any>> =
            STATES.flatMap { (name, state) -> GoldenCases.online.map { arrayOf(name, state, it) } }
    }
}
