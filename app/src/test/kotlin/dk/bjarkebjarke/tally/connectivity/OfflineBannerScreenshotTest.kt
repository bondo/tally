package dk.bjarkebjarke.tally.connectivity

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.captureGolden
import dk.bjarkebjarke.tally.domain.connectivity.BannerState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * M2-35 goldens of the offline banner (SYNC-01, OQ-14; wireframe 06): light and dark in English and Danish and Danish
 * light at 200 % font scale (owner decision Q3 A), where the text wraps.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OfflineBannerScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun englishLight() = capture("OfflineBanner_en_light.png", dark = false)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun englishDark() = capture("OfflineBanner_en_dark.png", dark = true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun danishLight() = capture("OfflineBanner_da_light.png", dark = false)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun danishDark() = capture("OfflineBanner_da_dark.png", dark = true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun danishLightAt200PercentFontScale() = capture("OfflineBanner_da_light_font200.png", dark = false, fontScale = 2f)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun englishDarkAt200PercentFontScale() = capture("OfflineBanner_en_dark_font200.png", dark = true, fontScale = 2f)

    // M2-35.1 (R1-03): the bar online with changes unsent, same set.
    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun waitingEnglishLight() = capture("OfflineBannerWaiting_en_light.png", dark = false, BannerState.Waiting)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun waitingEnglishDark() = capture("OfflineBannerWaiting_en_dark.png", dark = true, BannerState.Waiting)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun waitingDanishLight() = capture("OfflineBannerWaiting_da_light.png", dark = false, BannerState.Waiting)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun waitingDanishDark() = capture("OfflineBannerWaiting_da_dark.png", dark = true, BannerState.Waiting)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun waitingDanishLightAt200PercentFontScale() =
        capture("OfflineBannerWaiting_da_light_font200.png", dark = false, BannerState.Waiting, fontScale = 2f)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun waitingEnglishDarkAt200PercentFontScale() =
        capture("OfflineBannerWaiting_en_dark_font200.png", dark = true, BannerState.Waiting, fontScale = 2f)

    private fun capture(
        fileName: String,
        dark: Boolean,
        state: BannerState = BannerState.Offline,
        fontScale: Float? = null,
    ) {
        compose.setContent {
            CompositionLocalProvider(
                LocalDensity provides
                    Density(
                        LocalDensity.current.density,
                        fontScale ?: LocalDensity.current.fontScale,
                    ),
            ) {
                TallyTheme(dark) { OfflineBanner(state) }
            }
        }
        compose.onRoot().captureGolden(fileName)
    }

    private companion object {
        const val DEVICE = "w360dp-h640dp-xhdpi"
    }
}
