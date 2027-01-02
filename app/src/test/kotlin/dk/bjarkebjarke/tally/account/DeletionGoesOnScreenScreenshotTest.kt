package dk.bjarkebjarke.tally.account

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import dk.bjarkebjarke.tally.TallyAppNoOps
import dk.bjarkebjarke.tally.captureGolden
import dk.bjarkebjarke.tally.start.StartUiState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// trace: M3-13.3.1.1 AUTH-04.5

/**
 * M3-13.3.1.1 goldens of what a start shows while it goes on with an account deletion (AUTH-04.5), through TallyApp as
 * the app hosts it: light and dark, English and Danish, and at 200 % font scale.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DeletionGoesOnScreenScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun englishLight() = capture("DeletionGoesOn_en_light.png", false)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun englishDark() = capture("DeletionGoesOn_en_dark.png", true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun danishLight() = capture("DeletionGoesOn_da_light.png", false)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun danishDark() = capture("DeletionGoesOn_da_dark.png", true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun danishLightAt200PercentFontScale() = capture("DeletionGoesOn_da_light_font200.png", false, FONT_SCALE_200)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun englishDarkAt200PercentFontScale() = capture("DeletionGoesOn_en_dark_font200.png", true, FONT_SCALE_200)

    private fun capture(
        fileName: String,
        dark: Boolean,
        fontScale: Float = 1f,
    ) {
        RuntimeEnvironment.setFontScale(fontScale)
        compose.setContent { TallyAppNoOps(StartUiState.Deleting, darkTheme = dark) }
        compose.onRoot().captureGolden(fileName)
    }

    private companion object {
        const val DEVICE = "w360dp-h640dp-xhdpi"
        const val FONT_SCALE_200 = 2f
    }
}
