package dk.bjarkebjarke.tally.household

import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.captureGolden
import dk.bjarkebjarke.tally.domain.household.HouseholdMember
import dk.bjarkebjarke.tally.domain.household.HouseholdState
import dk.bjarkebjarke.tally.noOpHouseholdActions
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * M1-21.2 and M1-21.3 goldens of the leave (wireframe 34), remove (35), make owner (36) and delete (37) dialogs
 * over the household screen, in light and dark in English and Danish and in Danish light at 200 % font scale
 * (owner decision Q3 A).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HouseholdManageDialogScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun removeEnglishLight() = capture("ManageRemove_en_light.png", REMOVE, dark = false)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun removeEnglishDark() = capture("ManageRemove_en_dark.png", REMOVE, dark = true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun removeDanishLight() = capture("ManageRemove_da_light.png", REMOVE, dark = false)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun removeDanishDark() = capture("ManageRemove_da_dark.png", REMOVE, dark = true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun removeDanishLightAt200PercentFontScale() =
        capture("ManageRemove_da_light_font200.png", REMOVE, dark = false, fontScale = FONT_SCALE_200)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun removeEnglishDarkAt200PercentFontScale() =
        capture("ManageRemove_en_dark_font200.png", REMOVE, dark = true, fontScale = FONT_SCALE_200)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun makeOwnerEnglishLight() = capture("ManageMakeOwner_en_light.png", MAKE_OWNER, dark = false)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun makeOwnerEnglishDark() = capture("ManageMakeOwner_en_dark.png", MAKE_OWNER, dark = true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun makeOwnerDanishLight() = capture("ManageMakeOwner_da_light.png", MAKE_OWNER, dark = false)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun makeOwnerDanishDark() = capture("ManageMakeOwner_da_dark.png", MAKE_OWNER, dark = true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun makeOwnerDanishLightAt200PercentFontScale() =
        capture("ManageMakeOwner_da_light_font200.png", MAKE_OWNER, dark = false, fontScale = FONT_SCALE_200)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun makeOwnerEnglishDarkAt200PercentFontScale() =
        capture("ManageMakeOwner_en_dark_font200.png", MAKE_OWNER, dark = true, fontScale = FONT_SCALE_200)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun leaveEnglishLight() = capture("ManageLeave_en_light.png", ManageConfirm.Leave, dark = false)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun leaveEnglishDark() = capture("ManageLeave_en_dark.png", ManageConfirm.Leave, dark = true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun leaveDanishLight() = capture("ManageLeave_da_light.png", ManageConfirm.Leave, dark = false)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun leaveDanishDark() = capture("ManageLeave_da_dark.png", ManageConfirm.Leave, dark = true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun leaveDanishLightAt200PercentFontScale() =
        capture("ManageLeave_da_light_font200.png", ManageConfirm.Leave, dark = false, fontScale = FONT_SCALE_200)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun leaveEnglishDarkAt200PercentFontScale() =
        capture("ManageLeave_en_dark_font200.png", ManageConfirm.Leave, dark = true, fontScale = FONT_SCALE_200)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun deleteEnglishLight() = capture("ManageDelete_en_light.png", ManageConfirm.Delete, dark = false)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun deleteEnglishDark() = capture("ManageDelete_en_dark.png", ManageConfirm.Delete, dark = true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun deleteDanishLight() = capture("ManageDelete_da_light.png", ManageConfirm.Delete, dark = false)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun deleteDanishDark() = capture("ManageDelete_da_dark.png", ManageConfirm.Delete, dark = true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun deleteDanishLightAt200PercentFontScale() =
        capture("ManageDelete_da_light_font200.png", ManageConfirm.Delete, dark = false, fontScale = FONT_SCALE_200)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun deleteEnglishDarkAt200PercentFontScale() =
        capture("ManageDelete_en_dark_font200.png", ManageConfirm.Delete, dark = true, fontScale = FONT_SCALE_200)

    private fun capture(
        fileName: String,
        confirm: ManageConfirm,
        dark: Boolean,
        fontScale: Float? = null,
    ) {
        // The dialog is its own window, which ignores a LocalDensity override: the system font scale applies.
        if (fontScale != null) RuntimeEnvironment.setFontScale(fontScale)
        compose.setContent {
            TallyTheme(dark) { HouseholdScreen(live(confirm), noOpHouseholdActions()) }
        }
        // Two roots: the screen, then the dialog's own window; the golden is the dialog.
        compose.onAllNodes(isRoot())[1].captureGolden(fileName)
    }

    private fun live(confirm: ManageConfirm) =
        HouseholdUiState(
            loaded = true,
            myUid = "sam",
            householdId = "h1",
            household = HouseholdState.Live("Vestergade 12", "sam"),
            members =
                listOf(
                    HouseholdMember("sam", "Sam Jensen"),
                    HouseholdMember("anna", "Anna Jensen"),
                    HouseholdMember("mikkel", "Mikkel"),
                ),
            confirm = confirm,
        )

    private companion object {
        const val DEVICE = "w360dp-h640dp-xhdpi"
        const val FONT_SCALE_200 = 2f
        val REMOVE = ManageConfirm.Remove("anna", "Anna Jensen")
        val MAKE_OWNER = ManageConfirm.MakeOwner("anna", "Anna Jensen")
    }
}
