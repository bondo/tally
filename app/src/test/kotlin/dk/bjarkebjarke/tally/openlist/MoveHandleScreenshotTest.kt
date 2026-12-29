package dk.bjarkebjarke.tally.openlist

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Density
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import dk.bjarkebjarke.tally.OpenListScreenNoOps
import dk.bjarkebjarke.tally.ScreenshotOptions
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.captureGolden
import dk.bjarkebjarke.tally.domain.list.HandOrder
import dk.bjarkebjarke.tally.domain.list.ItemFilter
import dk.bjarkebjarke.tally.domain.list.ItemOrder
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.OpenList
import dk.bjarkebjarke.tally.domain.list.Progress
import dk.bjarkebjarke.tally.domain.list.Sharing
import dk.bjarkebjarke.tally.domain.list.TallyList
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant

// trace: M2-270.9.1.1 ITEM-08.5

/**
 * M2-270.9.1.1 goldens of My order: a collection with a handle on each row (wireframes 75 and, at 200 % font scale,
 * 85) and the handle's menu over a plain list (wireframe 76, the whole screen, so the handle's colour shows too).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MoveHandleScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun rowsEnglishLight() = captureRows("OpenListMyOrder_en_light.png", dark = false)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun rowsEnglishDark() = captureRows("OpenListMyOrder_en_dark.png", dark = true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun rowsDanishLight() = captureRows("OpenListMyOrder_da_light.png", dark = false)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun rowsDanishDark() = captureRows("OpenListMyOrder_da_dark.png", dark = true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun rowsDanishLight200() = captureRows("OpenListMyOrder_da_light_font200.png", dark = false, FONT_200)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun rowsEnglishDark200() = captureRows("OpenListMyOrder_en_dark_font200.png", dark = true, FONT_200)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun menuEnglishLight() = captureMenu("MoveMenu_en_light.png", "Move Milk", dark = false)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun menuEnglishDark() = captureMenu("MoveMenu_en_dark.png", "Move Milk", dark = true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun menuDanishLight() = captureMenu("MoveMenu_da_light.png", "Flyt Milk", dark = false)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun menuDanishDark() = captureMenu("MoveMenu_da_dark.png", "Flyt Milk", dark = true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun menuDanishLight200() = captureMenu("MoveMenu_da_light_font200.png", "Flyt Milk", dark = false, FONT_200)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun menuEnglishDark200() = captureMenu("MoveMenu_en_dark_font200.png", "Move Milk", dark = true, FONT_200)

    private fun captureRows(
        fileName: String,
        dark: Boolean,
        fontScale: Float? = null,
    ) {
        show(collection(), dark, fontScale)
        compose.onRoot().captureGolden(fileName)
    }

    // The menu is in a window of its own, so the whole screen is captured. Roborazzi reads the screen's last frame for
    // that, not a fresh one (GoldenCapture.kt, issues 448 and 501): if these flake in CI, that is where to look.
    @OptIn(ExperimentalRoborazziApi::class)
    private fun captureMenu(
        fileName: String,
        handle: String,
        dark: Boolean,
        fontScale: Float? = null,
    ) {
        show(plain(), dark, fontScale)
        // A semantics click leaves no ripple on the handle, which would be caught halfway.
        compose.onNodeWithContentDescription(handle).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        captureScreenRoboImage("src/test/screenshots/$fileName", roborazziOptions = ScreenshotOptions.exact)
    }

    private fun show(
        state: OpenListUiState,
        dark: Boolean,
        fontScale: Float?,
    ) {
        // The menu's own window takes the font scale from the system, not from the screen's LocalDensity.
        if (fontScale != null) RuntimeEnvironment.setFontScale(fontScale)
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale ?: 1f)) {
                TallyTheme(dark) { OpenListScreenNoOps(state) }
            }
        }
    }

    private fun item(
        name: String,
        have: Boolean,
        year: Int? = null,
        re: Int? = null,
    ) = ListItem(name, name, have, year, re, "u", Instant.EPOCH, Instant.EPOCH, "u")

    /** A list in My order: [rows] as arranged by hand, so its handles show. */
    private fun inMyOrder(
        name: String,
        kind: ListKind,
        sharing: Sharing,
        rows: List<ListItem>,
    ): OpenListUiState.Loaded {
        val have = rows.count { it.have }
        val list =
            TallyList(
                "l1",
                kind,
                name,
                "u",
                null,
                Instant.EPOCH,
                Instant.EPOCH,
                rows.size,
                have,
                sort = ItemOrder.HAND,
            )
        val order = HandOrder(rows.map { it.id }, emptyMap())
        return OpenListUiState.Loaded(
            name,
            kind,
            Progress(have, rows.size),
            sharing,
            rows,
            ItemFilter.ALL,
            false,
            sort = ItemOrder.HAND,
            hand = HandRows(order, OpenList.Open(list, rows)),
        )
    }

    private fun collection() =
        inMyOrder(
            "Mobiles",
            ListKind.COLLECTION,
            Sharing.Shared("Anna"),
            listOf(
                item("Heart", false, 1986),
                item("Angel with trumpet and two small stars, gold-plated", true, 1989),
                item("Reindeer", false, 1990, 2020),
                item("Bell", true, 1984),
                item("Star", true, 1985, 2015),
            ),
        )

    private fun plain() =
        inMyOrder(
            "Indkøb",
            ListKind.PLAIN,
            Sharing.Shared(null),
            listOf(
                item("Rye bread", false),
                item("Bread", true),
                item("Bananas", false),
                item("Milk", true),
                item("Cheese", false),
                item("Butter", false),
                item("Eggs", false),
                item("Coffee", false),
            ),
        )

    private companion object {
        const val DEVICE = "w360dp-h640dp-xhdpi"
        const val FONT_200 = 2f
    }
}
