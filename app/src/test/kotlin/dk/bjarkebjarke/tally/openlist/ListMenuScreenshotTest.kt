package dk.bjarkebjarke.tally.openlist

import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.captureGolden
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
 * M2-34 goldens of the open list's menu (wireframe 10): in no household (Share disabled with the reason; English
 * light, Danish light and Danish at 200 % font scale), and Stop sharing for the creator of a shared list (English
 * light, Danish light).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ListMenuScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun noHouseholdEnglish() = capture("ListMenu_noHousehold_en_light.png", "List menu", Sharing.Private, null)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun noHouseholdDanish() = capture("ListMenu_noHousehold_da_light.png", "Listemenu", Sharing.Private, null)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun noHouseholdDanishAt200PercentFontScale() =
        capture("ListMenu_noHousehold_da_light_font200.png", "Listemenu", Sharing.Private, null, FONT_SCALE_200)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun sharedEnglish() = capture("ListMenu_shared_en_light.png", "List menu", Sharing.Shared(null), "Home")

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun sharedDanish() = capture("ListMenu_shared_da_light.png", "Listemenu", Sharing.Shared(null), "Home")

    private fun capture(
        fileName: String,
        menuDescription: String,
        sharing: Sharing,
        household: String?,
        fontScale: Float? = null,
    ) {
        if (fontScale != null) RuntimeEnvironment.setFontScale(fontScale)
        compose.setContent {
            TallyTheme(false) {
                OpenListScreen(
                    OpenListUiState.Loaded(
                        "Board games",
                        ListKind.PLAIN,
                        Progress(2, 30),
                        sharing,
                        emptyList(),
                        onlyMissing = false,
                        empty = false,
                        mine = true,
                        household = household,
                    ),
                )
            }
        }
        compose.onNodeWithContentDescription(menuDescription).performClick()
        // Two roots: the screen, then the menu's own popup window; the golden is the menu.
        compose.onAllNodes(isRoot()).let { it[it.fetchSemanticsNodes().lastIndex] }.captureGolden(fileName)
    }

    private companion object {
        const val DEVICE = "w360dp-h640dp-xhdpi"
        const val FONT_SCALE_200 = 2f
    }
}
