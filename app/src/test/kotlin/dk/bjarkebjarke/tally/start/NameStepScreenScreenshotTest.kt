package dk.bjarkebjarke.tally.start

import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.captureGolden
import dk.bjarkebjarke.tally.domain.NameError
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * M1-39.2 goldens of the name step (wireframe 42, AUTH-12): the name filled in from Google and the "Enter your name"
 * error, light and dark in English and Danish, and one Danish light golden of each at 200 % font scale. Inside a
 * Surface, as the app hosts the screen. Same small fixed device as EmailSignInScreenScreenshotTest.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NameStepScreenScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun googleEnglishLight() = capture("NameStepGoogle_en_light.png", GOOGLE, dark = false)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun googleEnglishDark() = capture("NameStepGoogle_en_dark.png", GOOGLE, dark = true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun googleDanishLight() = capture("NameStepGoogle_da_light.png", GOOGLE, dark = false)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun googleDanishDark() = capture("NameStepGoogle_da_dark.png", GOOGLE, dark = true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun googleDanishLightAt200PercentFontScale() =
        capture("NameStepGoogle_da_light_font200.png", GOOGLE, dark = false, fontScale = FONT_SCALE_200)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun googleEnglishDarkAt200PercentFontScale() =
        capture("NameStepGoogle_en_dark_font200.png", GOOGLE, dark = true, fontScale = FONT_SCALE_200)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun emptyEnglishLight() = capture("NameStepEmpty_en_light.png", EMPTY, dark = false)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun emptyEnglishDark() = capture("NameStepEmpty_en_dark.png", EMPTY, dark = true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun emptyDanishLight() = capture("NameStepEmpty_da_light.png", EMPTY, dark = false)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun emptyDanishDark() = capture("NameStepEmpty_da_dark.png", EMPTY, dark = true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun emptyDanishLightAt200PercentFontScale() =
        capture("NameStepEmpty_da_light_font200.png", EMPTY, dark = false, fontScale = FONT_SCALE_200)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun emptyEnglishDarkAt200PercentFontScale() =
        capture("NameStepEmpty_en_dark_font200.png", EMPTY, dark = true, fontScale = FONT_SCALE_200)

    private fun capture(
        fileName: String,
        state: NameStepUiState,
        dark: Boolean,
        fontScale: Float? = null,
    ) {
        compose.setContent {
            WithFontScale(fontScale) {
                TallyTheme(dark) { Surface { NameStepScreen(state, NameStepActions({}, {}, {})) } }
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
        val GOOGLE = NameStepUiState(name = "Sam Jensen", fromGoogle = true)
        val EMPTY = NameStepUiState(name = "", fromGoogle = false, nameError = NameError.Empty)
    }
}
