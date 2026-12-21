package dk.bjarkebjarke.tally.household

import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import dk.bjarkebjarke.tally.TallyAppNoOps
import dk.bjarkebjarke.tally.captureGolden
import dk.bjarkebjarke.tally.domain.start.HouseholdNotice
import dk.bjarkebjarke.tally.domain.start.StartStep
import dk.bjarkebjarke.tally.start.StartUiState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * M1-21.1 goldens of the notice dialog over the home (wireframes 20 and 40, R1-03): the removal notice with the
 * household name in light and dark in English and Danish and in Danish light at 200 % font scale (owner decision Q3 A),
 * and the household-deleted notice without a name in the same five.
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
    fun removedEnglishDarkAt200PercentFontScale() =
        capture("NoticeRemoved_en_dark_font200.png", REMOVED, dark = true, fontScale = FONT_SCALE_200)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun deletedWithoutANameEnglishLight() = capture("NoticeDeletedNoName_en_light.png", DELETED, dark = false)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun deletedWithoutANameDanishLight() = capture("NoticeDeletedNoName_da_light.png", DELETED, dark = false)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun deletedWithoutANameEnglishDark() = capture("NoticeDeletedNoName_en_dark.png", DELETED, dark = true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun deletedWithoutANameDanishDark() = capture("NoticeDeletedNoName_da_dark.png", DELETED, dark = true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun deletedWithoutANameDanishLightAt200PercentFontScale() =
        capture("NoticeDeletedNoName_da_light_font200.png", DELETED, dark = false, fontScale = FONT_SCALE_200)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun deletedWithoutANameEnglishDarkAt200PercentFontScale() =
        capture("NoticeDeletedNoName_en_dark_font200.png", DELETED, dark = true, fontScale = FONT_SCALE_200)

    private fun capture(
        fileName: String,
        notice: HouseholdNotice,
        dark: Boolean,
        fontScale: Float? = null,
    ) {
        // The dialog is its own window, which ignores a LocalDensity override: the system font scale applies.
        if (fontScale != null) RuntimeEnvironment.setFontScale(fontScale)
        compose.setContent {
            TallyAppNoOps(StartUiState.Ready(StartStep.Notice(notice)), darkTheme = dark)
        }
        // Two roots: the home, then the dialog's own window; the golden is the dialog.
        compose.onAllNodes(isRoot())[1].captureGolden(fileName)
    }

    private companion object {
        const val DEVICE = "w360dp-h640dp-xhdpi"
        const val FONT_SCALE_200 = 2f
        val REMOVED = HouseholdNotice.Removed("Vestergade 12")
        val DELETED = HouseholdNotice.HouseholdDeleted(null)
    }
}
