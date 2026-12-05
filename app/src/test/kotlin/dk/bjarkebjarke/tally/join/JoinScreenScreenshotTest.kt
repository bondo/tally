package dk.bjarkebjarke.tally.join

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import dk.bjarkebjarke.tally.TallyApp
import dk.bjarkebjarke.tally.captureGolden
import dk.bjarkebjarke.tally.domain.start.StartStep
import dk.bjarkebjarke.tally.start.StartUiState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * M1-20.3 goldens of the join screen (HH-03, wireframes 16 and 17), rendered through TallyApp over the home as the app
 * hosts it: the invite in light and dark in English and Danish, Danish light at 200 % font scale (owner decision Q3 A),
 * the invite with the failed-join message and the unusable invite in the same five.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class JoinScreenScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun openEnglishLight() = capture("JoinScreenOpen_en_light.png", OPEN, dark = false)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun openEnglishDark() = capture("JoinScreenOpen_en_dark.png", OPEN, dark = true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun openDanishLight() = capture("JoinScreenOpen_da_light.png", OPEN, dark = false)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun openDanishDark() = capture("JoinScreenOpen_da_dark.png", OPEN, dark = true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun openDanishLightAt200PercentFontScale() =
        capture("JoinScreenOpen_da_light_font200.png", OPEN, dark = false, fontScale = FONT_SCALE_200)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun failedJoinEnglishLight() = capture("JoinScreenFailedJoin_en_light.png", FAILED_JOIN, dark = false)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun failedJoinEnglishDark() = capture("JoinScreenFailedJoin_en_dark.png", FAILED_JOIN, dark = true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun failedJoinDanishLight() = capture("JoinScreenFailedJoin_da_light.png", FAILED_JOIN, dark = false)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun failedJoinDanishDark() = capture("JoinScreenFailedJoin_da_dark.png", FAILED_JOIN, dark = true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun failedJoinDanishLightAt200PercentFontScale() =
        capture("JoinScreenFailedJoin_da_light_font200.png", FAILED_JOIN, dark = false, fontScale = FONT_SCALE_200)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun unusableEnglishLight() = capture("JoinScreenUnusable_en_light.png", JoinUiState.Unusable, dark = false)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun unusableEnglishDark() = capture("JoinScreenUnusable_en_dark.png", JoinUiState.Unusable, dark = true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun unusableDanishLight() = capture("JoinScreenUnusable_da_light.png", JoinUiState.Unusable, dark = false)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun unusableDanishDark() = capture("JoinScreenUnusable_da_dark.png", JoinUiState.Unusable, dark = true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun unusableDanishLightAt200PercentFontScale() =
        capture(
            "JoinScreenUnusable_da_light_font200.png",
            JoinUiState.Unusable,
            dark = false,
            fontScale = FONT_SCALE_200,
        )

    private fun capture(
        fileName: String,
        state: JoinUiState,
        dark: Boolean,
        fontScale: Float? = null,
    ) {
        compose.setContent {
            WithFontScale(fontScale) {
                TallyApp(
                    StartUiState.Ready(StartStep.Home),
                    darkTheme = dark,
                    pendingInvite = CODE,
                    join = { _, _ -> JoinScreen(state, JoinActions({}, {}, {})) },
                )
            }
        }
        compose.onRoot().captureGolden(fileName)
    }

    @Composable
    private fun WithFontScale(
        fontScale: Float?,
        content: @Composable () -> Unit,
    ) {
        if (fontScale == null) {
            content()
        } else {
            CompositionLocalProvider(
                LocalDensity provides Density(LocalDensity.current.density, fontScale = fontScale),
                content = content,
            )
        }
    }

    private companion object {
        const val DEVICE = "w360dp-h640dp-xhdpi"
        const val FONT_SCALE_200 = 2f
        const val CODE = "Kq3ZtW9xLm2RbV7nPc4D_Zx8Qw1Er5Ty3Ui7Op9As2D"
        val OPEN = JoinUiState.Open("Vestergade 12")
        val FAILED_JOIN = JoinUiState.Open("Vestergade 12", message = JoinMessage.Failed)
    }
}
