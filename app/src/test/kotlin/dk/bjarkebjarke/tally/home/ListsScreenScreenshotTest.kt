package dk.bjarkebjarke.tally.home

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import dk.bjarkebjarke.tally.HomeScreenNoOps
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.captureGolden
import dk.bjarkebjarke.tally.domain.connectivity.BannerState
import dk.bjarkebjarke.tally.domain.list.ListRow
import dk.bjarkebjarke.tally.domain.list.Progress
import dk.bjarkebjarke.tally.domain.list.Sharing
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * M2-29 goldens of the Lists screen (LIST-01, wireframe 02) with three rows (shared with a creator, shared with an
 * unknown creator, private with no items): light and dark in English and Danish and Danish light at 200 % font scale
 * (owner decision Q3 A).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ListsScreenScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun englishLight() = capture("ListsScreen_en_light.png", dark = false)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun englishDark() = capture("ListsScreen_en_dark.png", dark = true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun danishLight() = capture("ListsScreen_da_light.png", dark = false)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun danishDark() = capture("ListsScreen_da_dark.png", dark = true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun danishLightAt200PercentFontScale() = capture("ListsScreen_da_light_font200.png", dark = false, fontScale = 2f)

    // M2-75: the offline bar over the lists (SYNC-01): English dark at 200 % and Danish light at 100 %.
    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun englishDarkAt200PercentFontScaleOffline() =
        capture("ListsScreen_en_dark_font200_offline.png", dark = true, fontScale = 2f, banner = BannerState.Offline)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun danishLightOffline() = capture("ListsScreen_da_light_offline.png", dark = false, banner = BannerState.Offline)

    private fun capture(
        fileName: String,
        dark: Boolean,
        fontScale: Float? = null,
        banner: BannerState = BannerState.None,
    ) {
        compose.setContent {
            CompositionLocalProvider(
                LocalDensity provides
                    Density(
                        LocalDensity.current.density,
                        fontScale ?: LocalDensity.current.fontScale,
                    ),
            ) {
                TallyTheme(
                    dark,
                ) {
                    HomeScreenNoOps(
                        state = ListsUiState.Loaded(ROWS, banner = banner),
                        avatarInitial = "S",
                        onAccount = {},
                    )
                }
            }
        }
        compose.onRoot().captureGolden(fileName)
    }

    private companion object {
        const val DEVICE = "w360dp-h640dp-xhdpi"
        val ROWS =
            listOf(
                ListRow("a", "Christmas mobiles", Progress(12, 30), Sharing.Shared("Anna")),
                ListRow("b", "Indkøb", Progress(2, 11), Sharing.Shared(null)),
                ListRow("c", "Board games", Progress(0, 0), Sharing.Private),
            )
    }
}
