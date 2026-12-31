package dk.bjarkebjarke.tally.openlist

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import dk.bjarkebjarke.tally.OpenListScreenNoOps
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.captureGolden
import dk.bjarkebjarke.tally.domain.connectivity.BannerState
import dk.bjarkebjarke.tally.domain.list.HistoryChange
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemFilter
import dk.bjarkebjarke.tally.domain.list.ItemStep
import dk.bjarkebjarke.tally.domain.list.ItemValues
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.Progress
import dk.bjarkebjarke.tally.domain.list.Sharing
import dk.bjarkebjarke.tally.domain.list.StepsOffered
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant

/**
 * M2-31.3 goldens of the open list: the collection list (wireframe 05), the plain list (22) and the empty
 * collection (13), in light and dark in English and Danish and in Danish light at 200 % font scale
 * (owner decision Q3 A). M2-79.2: the plain list with the message of dropped changes, in the pairwise set.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OpenListScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun collectionEnglishLight() = capture("OpenListCollection_en_light.png", collection(), false)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun collectionEnglishDark() = capture("OpenListCollection_en_dark.png", collection(), true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun collectionDanishLight() = capture("OpenListCollection_da_light.png", collection(), false)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun collectionDanishDark() = capture("OpenListCollection_da_dark.png", collection(), true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun collectionDanishLight200() = capture("OpenListCollection_da_light_font200.png", collection(), false, FONT_200)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun plainEnglishLight() = capture("OpenListPlain_en_light.png", plain(), false)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun plainEnglishDark() = capture("OpenListPlain_en_dark.png", plain(), true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun plainDanishLight() = capture("OpenListPlain_da_light.png", plain(), false)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun plainDanishDark() = capture("OpenListPlain_da_dark.png", plain(), true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun plainDanishLight200() = capture("OpenListPlain_da_light_font200.png", plain(), false, FONT_200)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun emptyEnglishLight() = capture("OpenListEmpty_en_light.png", emptyCollection(), false)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun emptyEnglishDark() = capture("OpenListEmpty_en_dark.png", emptyCollection(), true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun emptyDanishLight() = capture("OpenListEmpty_da_light.png", emptyCollection(), false)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun emptyDanishDark() = capture("OpenListEmpty_da_dark.png", emptyCollection(), true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun emptyDanishLight200() = capture("OpenListEmpty_da_light_font200.png", emptyCollection(), false, FONT_200)

    // M2-75: offline, the bar over the bottom of the list (SYNC-01): English dark at 200 % and Danish light at 100 %.
    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun collectionEnglishDark200Offline() =
        capture("OpenListCollection_en_dark_font200_offline.png", collection(), true, FONT_200, BannerState.Offline)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun collectionDanishLightOffline() =
        capture("OpenListCollection_da_light_offline.png", collection(), false, banner = BannerState.Offline)

    // M2-75: offline, the bar over the bottom of the list (SYNC-01): English dark at 200 % and Danish light at 100 %.
    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun plainEnglishDark200Offline() =
        capture("OpenListPlain_en_dark_font200_offline.png", plain(), true, FONT_200, BannerState.Offline)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun plainDanishLightOffline() =
        capture("OpenListPlain_da_light_offline.png", plain(), false, banner = BannerState.Offline)

    // M2-75: offline, the bar over the bottom of the list (SYNC-01): English dark at 200 % and Danish light at 100 %.
    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun emptyEnglishDark200Offline() =
        capture("OpenListEmpty_en_dark_font200_offline.png", emptyCollection(), true, FONT_200, BannerState.Offline)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun emptyDanishLightOffline() =
        capture("OpenListEmpty_da_light_offline.png", emptyCollection(), false, banner = BannerState.Offline)

    // M2-170: a filter that leaves nothing to show, its chip on.
    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun noneHadEnglishLight() = capture("OpenListNoneHad_en_light.png", noneHad(), false)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun noneHadEnglishDark() = capture("OpenListNoneHad_en_dark.png", noneHad(), true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun noneHadDanishLight() = capture("OpenListNoneHad_da_light.png", noneHad(), false)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun noneHadDanishDark() = capture("OpenListNoneHad_da_dark.png", noneHad(), true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun noneHadDanishLight200() = capture("OpenListNoneHad_da_light_font200.png", noneHad(), false, FONT_200)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun noneHadEnglishDark200() = capture("OpenListNoneHad_en_dark_font200.png", noneHad(), true, FONT_200)

    // M2-79.2: the message of changes dropped after their resend, in the plural.
    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun droppedEnglishLight() = captureDropped("OpenListDropped_en_light.png", false)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun droppedEnglishDark() = captureDropped("OpenListDropped_en_dark.png", true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun droppedDanishLight() = captureDropped("OpenListDropped_da_light.png", false)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun droppedDanishDark() = captureDropped("OpenListDropped_da_dark.png", true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun droppedDanishLight200() = captureDropped("OpenListDropped_da_light_font200.png", false, FONT_200)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun droppedEnglishDark200() = captureDropped("OpenListDropped_en_dark_font200.png", true, FONT_200)

    // M2-116: a list whose items this phone does not hold. The state shows only offline, so every case is offline.
    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun notOnPhoneEnglishLight() = captureNotOnPhone("OpenListNotOnPhone_en_light.png", false)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun notOnPhoneEnglishDark() = captureNotOnPhone("OpenListNotOnPhone_en_dark.png", true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun notOnPhoneDanishLight() = captureNotOnPhone("OpenListNotOnPhone_da_light.png", false)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun notOnPhoneDanishDark() = captureNotOnPhone("OpenListNotOnPhone_da_dark.png", true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun notOnPhoneDanishLight200() = captureNotOnPhone("OpenListNotOnPhone_da_light_font200.png", false, FONT_200)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun notOnPhoneEnglishDark200() = captureNotOnPhone("OpenListNotOnPhone_en_dark_font200.png", true, FONT_200)

    // M2-384.1: online, a list whose items have not come after a second.
    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun fetchingEnglishLight() = captureFetching("OpenListFetching_en_light.png", false)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun fetchingEnglishDark() = captureFetching("OpenListFetching_en_dark.png", true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun fetchingDanishLight() = captureFetching("OpenListFetching_da_light.png", false)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun fetchingDanishDark() = captureFetching("OpenListFetching_da_dark.png", true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun fetchingDanishLight200() = captureFetching("OpenListFetching_da_light_font200.png", false, FONT_200)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun fetchingEnglishDark200() = captureFetching("OpenListFetching_en_dark_font200.png", true, FONT_200)

    // M3-05.2: the message of an Undo (wireframe 47), Undo and Redo on; the other goldens show both off (46).
    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun undoneEnglishLight() = captureUndone("OpenListUndone_en_light.png", false)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun undoneEnglishDark() = captureUndone("OpenListUndone_en_dark.png", true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun undoneDanishLight() = captureUndone("OpenListUndone_da_light.png", false)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun undoneDanishDark() = captureUndone("OpenListUndone_da_dark.png", true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun undoneDanishLight200() = captureUndone("OpenListUndone_da_light_font200.png", false, FONT_200)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun undoneEnglishDark200() = captureUndone("OpenListUndone_en_dark_font200.png", true, FONT_200)

    private fun captureUndone(
        fileName: String,
        dark: Boolean,
        fontScale: Float = 1f,
    ) {
        val back = ItemStep.Done(HistoryChange.Add(ItemValues(ItemFields("Heart"), false, null)), "Heart")
        captureNotice(
            fileName,
            collection().copy(steps = StepsOffered(undo = true, redo = true)),
            OpenListNotice.Stepped(back, redo = false, n = 1),
            dark,
            fontScale,
        )
    }

    private fun captureNotOnPhone(
        fileName: String,
        dark: Boolean,
        fontScale: Float = 1f,
    ) = capture(fileName, OpenListUiState.NotOnPhone, dark, fontScale, BannerState.Offline)

    private fun captureFetching(
        fileName: String,
        dark: Boolean,
        fontScale: Float = 1f,
    ) {
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                TallyTheme(dark) {
                    OpenListScreenNoOps(OpenListUiState.NotOnPhone, fetching = true, listName = "Indkøb")
                }
            }
        }
        compose.onRoot().captureGolden(fileName)
    }

    private fun capture(
        fileName: String,
        state: OpenListUiState,
        dark: Boolean,
        fontScale: Float = 1f,
        banner: BannerState = BannerState.None,
    ) {
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                TallyTheme(dark) { OpenListScreenNoOps(state, banner = banner) }
            }
        }
        compose.onRoot().captureGolden(fileName)
    }

    /** M2-79.2: the plain list with the message of [DROPPED] changes. */
    private fun captureDropped(
        fileName: String,
        dark: Boolean,
        fontScale: Float = 1f,
    ) = captureNotice(fileName, plain(), DROPPED, dark, fontScale)

    /** The screen with a message, once its snackbar shows. */
    private fun captureNotice(
        fileName: String,
        state: OpenListUiState,
        notice: OpenListNotice,
        dark: Boolean,
        fontScale: Float,
    ) {
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                TallyTheme(dark) { OpenListScreenNoOps(state, notice = notice) }
            }
        }
        compose.waitForIdle() // the snackbar shows once its effect ran
        compose.onRoot().captureGolden(fileName)
    }

    private fun item(
        id: String,
        name: String,
        have: Boolean,
        year: Int? = null,
        re: Int? = null,
    ) = ListItem(id, name, have, year, re, "u", Instant.EPOCH, Instant.EPOCH, "u")

    private fun collection() =
        OpenListUiState.Loaded(
            "Christmas mobiles",
            ListKind.COLLECTION,
            Progress(2, 4),
            Sharing.Shared("Anna"),
            listOf(
                item("a", "Bell", true, 1984),
                item("b", "Star", true, 1985, 2015),
                item("c", "Heart", false, 1986),
                item("d", "Angel with trumpet and two small stars, gold-plated", false, 1989),
            ),
            ItemFilter.ALL,
            false,
        )

    private fun plain() =
        OpenListUiState.Loaded(
            "Indkøb",
            ListKind.PLAIN,
            Progress(1, 3),
            Sharing.Private,
            listOf(item("a", "Milk", true), item("b", "Bread", false), item("c", "Coffee beans, dark roast", false)),
            ItemFilter.ALL,
            false,
        )

    private fun noneHad() = collection().copy(progress = Progress(0, 4), rows = emptyList(), filter = ItemFilter.HAVE)

    private fun emptyCollection() =
        OpenListUiState.Loaded(
            "Board games",
            ListKind.COLLECTION,
            Progress(0, 0),
            Sharing.Private,
            emptyList(),
            ItemFilter.ALL,
            true,
        )

    private companion object {
        val DROPPED = OpenListNotice.ChangesDropped(2)
        const val DEVICE = "w360dp-h640dp-xhdpi"
        const val FONT_200 = 2f
    }
}
