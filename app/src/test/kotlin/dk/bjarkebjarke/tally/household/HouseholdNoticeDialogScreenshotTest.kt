package dk.bjarkebjarke.tally.household

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import dk.bjarkebjarke.tally.TallyApp
import dk.bjarkebjarke.tally.captureGolden
import dk.bjarkebjarke.tally.domain.start.HouseholdNotice
import dk.bjarkebjarke.tally.domain.start.StartStep
import dk.bjarkebjarke.tally.start.StartUiState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * M1-21.1 goldens of the notice dialog over the home (wireframes 20 and 40, R1-03): the removal notice with the
 * household name in light and dark in English and Danish and in Danish light at 200 % font scale (owner decision Q3 A),
 * and the household-deleted notice without a name in light in both languages.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HouseholdNoticeDialogScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun removedEnglishLight() = capture("NoticeRemoved_en_light.png", REMOVED, dark = false)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun removedEnglishDark() = capture("NoticeRemoved_en_dark.png", REMOVED, dark = true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun removedDanishLight() = capture("NoticeRemoved_da_light.png", REMOVED, dark = false)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun removedDanishDark() = capture("NoticeRemoved_da_dark.png", REMOVED, dark = true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun removedDanishLightAt200PercentFontScale() =
        capture("NoticeRemoved_da_light_font200.png", REMOVED, dark = false, fontScale = FONT_SCALE_200)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun deletedWithoutANameEnglishLight() = capture("NoticeDeletedNoName_en_light.png", DELETED, dark = false)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun deletedWithoutANameDanishLight() = capture("NoticeDeletedNoName_da_light.png", DELETED, dark = false)

    private fun capture(
        fileName: String,
        notice: HouseholdNotice,
        dark: Boolean,
        fontScale: Float? = null,
    ) {
        compose.setContent {
            WithFontScale(fontScale) { TallyApp(StartUiState.Ready(StartStep.Notice(notice)), darkTheme = dark) }
        }
        // Two roots: the home, then the dialog's own window; the golden is the dialog.
        compose.onAllNodes(isRoot())[1].captureGolden(fileName)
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
        val REMOVED = HouseholdNotice.Removed("Vestergade 12")
        val DELETED = HouseholdNotice.HouseholdDeleted(null)
    }
}
