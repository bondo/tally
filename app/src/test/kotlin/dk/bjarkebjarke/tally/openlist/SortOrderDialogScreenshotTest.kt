package dk.bjarkebjarke.tally.openlist

import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import dk.bjarkebjarke.tally.OpenListScreenNoOps
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.captureGolden
import dk.bjarkebjarke.tally.domain.list.ItemOrder
import dk.bjarkebjarke.tally.domain.list.ListKind
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// trace: M2-270.8.3 ITEM-08.2

/** M2-270.8.3 goldens of the Sort order dialog of a shared plain list (wireframes 73 and 86). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SortOrderDialogScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun englishLight() = capture("SortOrder_en_light.png", dark = false)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun englishDark() = capture("SortOrder_en_dark.png", dark = true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun danishLight() = capture("SortOrder_da_light.png", dark = false)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun danishDark() = capture("SortOrder_da_dark.png", dark = true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun danishLightAt200PercentFontScale() =
        capture("SortOrder_da_light_font200.png", dark = false, fontScale = FONT_SCALE_200)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun englishDarkAt200PercentFontScale() =
        capture("SortOrder_en_dark_font200.png", dark = true, fontScale = FONT_SCALE_200)

    private fun capture(
        fileName: String,
        dark: Boolean,
        fontScale: Float? = null,
    ) {
        // The dialog is its own window, which ignores a LocalDensity override: the system font scale applies.
        if (fontScale != null) RuntimeEnvironment.setFontScale(fontScale)
        compose.setContent {
            TallyTheme(dark) {
                OpenListScreenNoOps(OpenListUiState.Loading)
                SortOrderDialog(ListKind.PLAIN, ItemOrder.KIND, shared = true, onChoose = {}, onCancel = {})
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
