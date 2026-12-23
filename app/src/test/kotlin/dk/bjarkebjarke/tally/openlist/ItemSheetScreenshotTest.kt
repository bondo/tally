package dk.bjarkebjarke.tally.openlist

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import dk.bjarkebjarke.tally.OpenListScreenNoOps
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.captureGolden
import dk.bjarkebjarke.tally.domain.YearError
import dk.bjarkebjarke.tally.domain.list.ItemDraftErrors
import dk.bjarkebjarke.tally.domain.list.ItemFilter
import dk.bjarkebjarke.tally.domain.list.ListItem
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
import java.time.Instant

/**
 * M2-32.5 goldens of the add sheets and the edit sheet over the open list: the collection add sheet with a year
 * error (wireframe 07), the plain add sheet (23) and the edit sheet (08), in light and dark in English
 * and Danish and in Danish light at 200 % font scale (owner decision Q3 A).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ItemSheetScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun addCollectionErrorEnglishLight() =
        capture("AddItemCollectionError_en_light.png", false) { CollectionAddSheet() }

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun addCollectionErrorEnglishDark() = capture("AddItemCollectionError_en_dark.png", true) { CollectionAddSheet() }

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun addCollectionErrorDanishLight() = capture("AddItemCollectionError_da_light.png", false) { CollectionAddSheet() }

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun addCollectionErrorDanishDark() = capture("AddItemCollectionError_da_dark.png", true) { CollectionAddSheet() }

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun addCollectionErrorDanishLight200() =
        capture("AddItemCollectionError_da_light_font200.png", false, FONT_200) { CollectionAddSheet() }

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun addCollectionErrorEnglishDark200() =
        capture("AddItemCollectionError_en_dark_font200.png", true, FONT_200) { CollectionAddSheet() }

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun addPlainEnglishLight() = capture("AddItemPlain_en_light.png", false) { PlainAddSheet() }

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun addPlainEnglishDark() = capture("AddItemPlain_en_dark.png", true) { PlainAddSheet() }

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun addPlainDanishLight() = capture("AddItemPlain_da_light.png", false) { PlainAddSheet() }

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun addPlainDanishDark() = capture("AddItemPlain_da_dark.png", true) { PlainAddSheet() }

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun addPlainDanishLight200() = capture("AddItemPlain_da_light_font200.png", false, FONT_200) { PlainAddSheet() }

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun addPlainEnglishDark200() = capture("AddItemPlain_en_dark_font200.png", true, FONT_200) { PlainAddSheet() }

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun editEnglishLight() = capture("EditItem_en_light.png", false) { EditSheet() }

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun editEnglishDark() = capture("EditItem_en_dark.png", true) { EditSheet() }

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun editDanishLight() = capture("EditItem_da_light.png", false) { EditSheet() }

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun editDanishDark() = capture("EditItem_da_dark.png", true) { EditSheet() }

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun editDanishLight200() = capture("EditItem_da_light_font200.png", false, FONT_200) { EditSheet() }

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun editEnglishDark200() = capture("EditItem_en_dark_font200.png", true, FONT_200) { EditSheet() }

    private fun capture(
        fileName: String,
        dark: Boolean,
        fontScale: Float? = null,
        sheet: @Composable () -> Unit,
    ) {
        // The sheet is a window of its own, which ignores a LocalDensity override: the system font scale applies.
        if (fontScale != null) RuntimeEnvironment.setFontScale(fontScale)
        compose.setContent {
            TallyTheme(dark) {
                OpenListScreenNoOps(list(ListKind.COLLECTION))
                sheet()
            }
        }
        // Two roots: the screen, then the sheet's own window; the golden is the sheet.
        compose.onAllNodes(isRoot())[1].captureGolden(fileName)
    }

    private fun fields(
        kind: ListKind,
        text: ItemSheetText,
        errors: ItemDraftErrors? = null,
    ) = ItemFieldsState(kind, text, errors, duplicateHint = false, maxYear = MAX_YEAR)

    @Composable
    private fun CollectionAddSheet() =
        AddItemSheet(
            AddItemSheetState(
                fields(
                    ListKind.COLLECTION,
                    ItemSheetText("Angel", "1984", "1890"),
                    ItemDraftErrors(null, null, YearError.OutOfRange),
                ),
                listFull = false,
            ),
            AddItemSheetActions({}, {}, {}, {}, {}, {}),
        )

    @Composable
    private fun PlainAddSheet() =
        AddItemSheet(
            AddItemSheetState(fields(ListKind.PLAIN, ItemSheetText("Milk", "", "")), listFull = false),
            AddItemSheetActions({}, {}, {}, {}, {}, {}),
        )

    @Composable
    private fun EditSheet() =
        EditItemSheet(
            EditItemSheetState(fields(ListKind.COLLECTION, ItemSheetText("Star", "1985", "2015")), have = true),
            EditItemSheetActions({}, {}, {}, {}, {}, {}, {}),
        )

    private fun list(kind: ListKind) =
        OpenListUiState.Loaded(
            "Christmas mobiles",
            kind,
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

    private fun item(
        id: String,
        name: String,
        have: Boolean,
        year: Int? = null,
        re: Int? = null,
    ) = ListItem(id, name, have, year, re, "u", Instant.EPOCH, Instant.EPOCH, "u")

    private companion object {
        const val DEVICE = "w360dp-h640dp-xhdpi"
        const val FONT_200 = 2f
        const val MAX_YEAR = 2076
    }
}
