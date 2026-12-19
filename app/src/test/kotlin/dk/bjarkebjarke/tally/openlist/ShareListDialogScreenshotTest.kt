package dk.bjarkebjarke.tally.openlist

import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import dk.bjarkebjarke.tally.OpenListScreenNoOps
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.captureGolden
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * M2-34 goldens of "Share with Home?" (VIS-02, wireframe 12), light and dark in English and Danish and Danish light at
 * 200 % font scale (owner decision Q3 A), and the same set for "Stop sharing?" (VIS-04).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ShareListDialogScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun shareEnglishLight() = capture("ShareList_en_light.png", ShareKind.Share, dark = false)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun shareEnglishDark() = capture("ShareList_en_dark.png", ShareKind.Share, dark = true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun shareDanishLight() = capture("ShareList_da_light.png", ShareKind.Share, dark = false)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun shareDanishDark() = capture("ShareList_da_dark.png", ShareKind.Share, dark = true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun shareDanishLightAt200PercentFontScale() =
        capture("ShareList_da_light_font200.png", ShareKind.Share, dark = false, fontScale = FONT_SCALE_200)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun shareEnglishDarkAt200PercentFontScale() =
        capture("ShareList_en_dark_font200.png", ShareKind.Share, dark = true, fontScale = FONT_SCALE_200)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun stopEnglishLight() = capture("StopSharing_en_light.png", ShareKind.Stop, dark = false)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun stopEnglishDark() = capture("StopSharing_en_dark.png", ShareKind.Stop, dark = true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun stopDanishLight() = capture("StopSharing_da_light.png", ShareKind.Stop, dark = false)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun stopDanishDark() = capture("StopSharing_da_dark.png", ShareKind.Stop, dark = true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun stopDanishLightAt200PercentFontScale() =
        capture("StopSharing_da_light_font200.png", ShareKind.Stop, dark = false, fontScale = FONT_SCALE_200)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun stopEnglishDarkAt200PercentFontScale() =
        capture("StopSharing_en_dark_font200.png", ShareKind.Stop, dark = true, fontScale = FONT_SCALE_200)

    private fun capture(
        fileName: String,
        kind: ShareKind,
        dark: Boolean,
        fontScale: Float? = null,
    ) {
        // The dialog is its own window, which ignores a LocalDensity override: the system font scale applies.
        if (fontScale != null) RuntimeEnvironment.setFontScale(fontScale)
        compose.setContent {
            TallyTheme(dark) {
                OpenListScreenNoOps(OpenListUiState.Loading)
                ShareListDialog(ShareAsk(kind, "Home"), {}, {})
            }
        }
        // Two roots: the screen, then the dialog's own window; the golden is the dialog.
        compose.onAllNodes(isRoot())[1].captureGolden(fileName)
    }

    private companion object {
        const val DEVICE = "w360dp-h640dp-xhdpi"
        const val FONT_SCALE_200 = 2f
    }
}
