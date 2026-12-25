package dk.bjarkebjarke.tally.join

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import dk.bjarkebjarke.tally.TallyApp
import dk.bjarkebjarke.tally.TallyAppNoOps
import dk.bjarkebjarke.tally.captureGolden
import dk.bjarkebjarke.tally.domain.start.StartStep
import dk.bjarkebjarke.tally.start.StartUiState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.ParameterizedRobolectricTestRunner.Parameters
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode

/**
 * M1-20.3 goldens of the join screen (HH-03, wireframes 16 and 17), rendered through TallyApp over the home as the app
 * hosts it: six states (the invite, the invite with the failed-join message, the unusable invite, already in a
 * household, no connection and, M2-316, the link of one's own
 * household), each in light and dark in English and Danish, in Danish light and English dark at
 * 200 % font scale (owner decision Q3 A, M2-75).
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class JoinScreenScreenshotTest(
    private val name: String,
    private val state: JoinUiState,
    private val locale: String,
    private val dark: Boolean,
    private val fontScale: Float,
) {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun golden() {
        RuntimeEnvironment.setQualifiers("+$locale-w360dp-h640dp-xhdpi")
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = fontScale)) {
                TallyAppNoOps(
                    StartUiState.Ready(StartStep.Home),
                    darkTheme = dark,
                    pendingInvite = "Kq3ZtW9xLm2RbV7nPc4D_Zx8Qw1Er5Ty3Ui7Op9As2D",
                    join = { _, _ -> JoinScreen(state, JoinActions({}, {}, {})) },
                )
            }
        }
        val theme = if (dark) "dark" else "light"
        val font = if (fontScale == 2f) "_font200" else ""
        compose.onRoot().captureGolden("JoinScreen${name}_${locale}_$theme$font.png")
    }

    companion object {
        private val STATES =
            mapOf(
                "Open" to JoinUiState.Open("Vestergade 12"),
                "FailedJoin" to JoinUiState.Open("Vestergade 12", message = JoinMessage.Failed),
                "Unusable" to JoinUiState.Unusable,
                "Already" to JoinUiState.AlreadyInHousehold,
                "Offline" to JoinUiState.NeedsConnection,
                "Member" to JoinUiState.OwnHousehold,
            )

        // Name, state, locale, dark, font scale: light and dark in en and da, da light and en dark at 200 % (M2-75).
        @JvmStatic
        @Parameters(name = "{0} {2} dark={3} font={4}")
        fun parameters(): List<Array<Any>> =
            STATES.flatMap { (name, state) ->
                listOf(
                    arrayOf(name, state, "en", false, 1f),
                    arrayOf(name, state, "en", true, 1f),
                    arrayOf(name, state, "da", false, 1f),
                    arrayOf(name, state, "da", true, 1f),
                    arrayOf(name, state, "da", false, 2f),
                    arrayOf(name, state, "en", true, 2f),
                )
            }
    }
}
