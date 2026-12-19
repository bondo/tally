package dk.bjarkebjarke.tally.account

import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import dk.bjarkebjarke.tally.NoOpExportActions
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.captureGolden
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// trace: M2-28

/** M2-28 goldens of the export choice (L17, wireframe 18's style): light, dark, English, Danish, Danish at 200 %. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ExportDialogScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun englishLight() = capture("ExportChoice_en_light.png", false)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun englishDark() = capture("ExportChoice_en_dark.png", true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun danishLight() = capture("ExportChoice_da_light.png", false)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun danishDark() = capture("ExportChoice_da_dark.png", true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun danishLightAt200PercentFontScale() = capture("ExportChoice_da_light_font200.png", false, 2f)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun englishDarkAt200PercentFontScale() = capture("ExportChoice_en_dark_font200.png", true, 2f)

    private fun capture(
        fileName: String,
        dark: Boolean,
        fontScale: Float? = null,
    ) {
        // The dialog is its own window, which ignores a LocalDensity override: the system font scale applies.
        if (fontScale != null) RuntimeEnvironment.setFontScale(fontScale)
        compose.setContent {
            TallyTheme(dark) { ExportDialog(ExportUiState(choosing = true), NoOpExportActions) }
        }
        // Two roots: the host, then the dialog's own window; the golden is the dialog.
        compose.onAllNodes(isRoot())[1].captureGolden(fileName)
    }

    private companion object {
        const val DEVICE = "w360dp-h640dp-xhdpi"
    }
}
