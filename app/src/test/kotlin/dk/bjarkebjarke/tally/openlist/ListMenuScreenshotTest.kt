package dk.bjarkebjarke.tally.openlist

import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import dk.bjarkebjarke.tally.OpenListScreenNoOps
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.captureGolden
import dk.bjarkebjarke.tally.domain.list.ItemFilter
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.Progress
import dk.bjarkebjarke.tally.domain.list.Sharing
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * M2-34 goldens of the open list's menu (wireframe 10): in no household (Share disabled with the reason, screen
 * ListMenuNoHousehold) and Stop sharing for the creator of a shared list (ListMenuShared); each light and dark in
 * English and Danish and Danish light at 200 % font scale (owner decision Q3 A).
 * M2-199.3.3.1: an archived list's menu, with Bring back and no Pin (screen ListMenuArchived).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ListMenuScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun noHouseholdEnglishLight() =
        capture("ListMenuNoHousehold_en_light.png", MenuCase("List menu", Sharing.Private, null), dark = false)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun noHouseholdEnglishDark() =
        capture("ListMenuNoHousehold_en_dark.png", MenuCase("List menu", Sharing.Private, null), dark = true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun noHouseholdDanishLight() =
        capture("ListMenuNoHousehold_da_light.png", MenuCase("Listemenu", Sharing.Private, null), dark = false)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun noHouseholdDanishDark() =
        capture("ListMenuNoHousehold_da_dark.png", MenuCase("Listemenu", Sharing.Private, null), dark = true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun noHouseholdDanishLightAt200PercentFontScale() =
        capture(
            "ListMenuNoHousehold_da_light_font200.png",
            MenuCase("Listemenu", Sharing.Private, null),
            dark = false,
            fontScale = FONT_SCALE_200,
        )

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun noHouseholdEnglishDarkAt200PercentFontScale() =
        capture(
            "ListMenuNoHousehold_en_dark_font200.png",
            MenuCase("List menu", Sharing.Private, null),
            dark = true,
            fontScale = FONT_SCALE_200,
        )

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun sharedEnglishLight() =
        capture("ListMenuShared_en_light.png", MenuCase("List menu", Sharing.Shared(null), "Home"), dark = false)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun sharedEnglishDark() =
        capture("ListMenuShared_en_dark.png", MenuCase("List menu", Sharing.Shared(null), "Home"), dark = true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun sharedDanishLight() =
        capture("ListMenuShared_da_light.png", MenuCase("Listemenu", Sharing.Shared(null), "Home"), dark = false)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun sharedDanishDark() =
        capture("ListMenuShared_da_dark.png", MenuCase("Listemenu", Sharing.Shared(null), "Home"), dark = true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun sharedDanishLightAt200PercentFontScale() =
        capture(
            "ListMenuShared_da_light_font200.png",
            MenuCase("Listemenu", Sharing.Shared(null), "Home"),
            dark = false,
            fontScale = FONT_SCALE_200,
        )

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun sharedEnglishDarkAt200PercentFontScale() =
        capture(
            "ListMenuShared_en_dark_font200.png",
            MenuCase("List menu", Sharing.Shared(null), "Home"),
            dark = true,
            fontScale = FONT_SCALE_200,
        )

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun archivedEnglishLight() =
        capture(
            "ListMenuArchived_en_light.png",
            MenuCase("List menu", Sharing.Private, null, archived = true),
            dark = false,
        )

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun archivedEnglishDark() =
        capture(
            "ListMenuArchived_en_dark.png",
            MenuCase("List menu", Sharing.Private, null, archived = true),
            dark = true,
        )

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun archivedDanishLight() =
        capture(
            "ListMenuArchived_da_light.png",
            MenuCase("Listemenu", Sharing.Private, null, archived = true),
            dark = false,
        )

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun archivedDanishDark() =
        capture(
            "ListMenuArchived_da_dark.png",
            MenuCase("Listemenu", Sharing.Private, null, archived = true),
            dark = true,
        )

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun archivedDanishLightAt200PercentFontScale() =
        capture(
            "ListMenuArchived_da_light_font200.png",
            MenuCase("Listemenu", Sharing.Private, null, archived = true),
            dark = false,
            fontScale = FONT_SCALE_200,
        )

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun archivedEnglishDarkAt200PercentFontScale() =
        capture(
            "ListMenuArchived_en_dark_font200.png",
            MenuCase("List menu", Sharing.Private, null, archived = true),
            dark = true,
            fontScale = FONT_SCALE_200,
        )

    private fun capture(
        fileName: String,
        menu: MenuCase,
        dark: Boolean,
        fontScale: Float? = null,
    ) {
        if (fontScale != null) RuntimeEnvironment.setFontScale(fontScale)
        compose.setContent {
            TallyTheme(dark) {
                OpenListScreenNoOps(
                    OpenListUiState.Loaded(
                        "Board games",
                        ListKind.PLAIN,
                        Progress(2, 30),
                        menu.sharing,
                        emptyList(),
                        filter = ItemFilter.ALL,
                        empty = false,
                        mine = true,
                        household = menu.household,
                        archived = menu.archived,
                    ),
                )
            }
        }
        compose.onNodeWithContentDescription(menu.description).performClick()
        // Two roots: the screen, then the menu's own popup window; the golden is the menu.
        compose.onAllNodes(isRoot()).let { it[it.fetchSemanticsNodes().lastIndex] }.captureGolden(fileName)
    }

    /** The list menu's button label (by language) and the list's sharing and household behind it. */
    private data class MenuCase(
        val description: String,
        val sharing: Sharing,
        val household: String?,
        val archived: Boolean = false,
    )

    private companion object {
        const val DEVICE = "w360dp-h640dp-xhdpi"
        const val FONT_SCALE_200 = 2f
    }
}
