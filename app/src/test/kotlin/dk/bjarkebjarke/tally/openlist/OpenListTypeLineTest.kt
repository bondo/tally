package dk.bjarkebjarke.tally.openlist

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import dk.bjarkebjarke.tally.OpenListScreenNoOps
import dk.bjarkebjarke.tally.Spacing
import dk.bjarkebjarke.tally.SummaryIconSize
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.list.ItemFilter
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.Progress
import dk.bjarkebjarke.tally.domain.list.Sharing
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant

// trace: M2-169 ITEM-05.7

private val ITEM = ListItem("1", "Bell", true, null, null, "u", Instant.EPOCH, Instant.EPOCH, "u")

private fun state(
    kind: ListKind,
    empty: Boolean = false,
    sharing: Sharing = Sharing.Private,
    readOnly: Boolean = false,
) = OpenListUiState.Loaded(
    "Board games",
    kind,
    if (empty) Progress(0, 0) else Progress(1, 3),
    sharing,
    if (empty) emptyList() else listOf(ITEM),
    ItemFilter.ALL,
    empty,
    readOnly = readOnly,
)

/** M2-169 (ITEM-05.7; wireframes 05, 13, 22): the list's type is first in the line under its name. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OpenListTypeLineTest {
    @get:Rule
    val compose = createComposeRule()

    private fun show(
        state: OpenListUiState,
        fontScale: Float = 1f,
    ) = compose.setContent {
        val density = LocalDensity.current.density
        CompositionLocalProvider(LocalDensity provides Density(density, fontScale)) {
            TallyTheme(false) { OpenListScreenNoOps(state) }
        }
    }

    private fun bounds(text: String): Rect = compose.onNodeWithText(text).fetchSemanticsNode().boundsInRoot

    private fun px(dp: Dp) = dp.value * compose.density.density

    /** [type] comes before [progress] and [sharing] in reading order, with room for its icon in front. */
    private fun assertTypeFirst(
        type: String,
        progress: String,
        sharing: String,
    ) {
        compose.onNodeWithText(type).assertIsDisplayed()
        val first = bounds(type)
        (first.left >= px(Spacing.l + SummaryIconSize) - 1) shouldBe true
        // reading order: type, progress, who can see it
        listOf(first, bounds(progress), bounds(sharing)).zipWithNext().forEach { (before, after) ->
            (after.top >= before.bottom || after.left >= before.right) shouldBe true
        }
    }

    @Test
    @Config(qualifiers = "en")
    fun aCollectionWithItemsSaysCollectionFirst() {
        show(state(ListKind.COLLECTION, sharing = Sharing.Shared("Anna")))
        assertTypeFirst("Collection", "1 of 3", "Shared by Anna")
    }

    @Test
    @Config(qualifiers = "en")
    fun aPlainListWithItemsSaysPlainListFirst() {
        show(state(ListKind.PLAIN))
        assertTypeFirst("Plain list", "1 of 3", "Private")
        compose.onNodeWithText("Collection").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "en")
    fun anEmptyCollectionSaysCollectionFirst() {
        show(state(ListKind.COLLECTION, empty = true))
        assertTypeFirst("Collection", "No items yet", "Private")
    }

    @Test
    @Config(qualifiers = "da")
    fun anEmptyPlainListSaysItsTypeFirstInDanish() {
        show(state(ListKind.PLAIN, empty = true))
        assertTypeFirst("Almindelig liste", "Ingen ting endnu", "Privat")
        compose.onNodeWithText("Samling").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "en")
    fun aReadOnlyListSaysItsType() {
        show(state(ListKind.COLLECTION, readOnly = true))
        assertTypeFirst("Collection", "1 of 3", "Private")
    }

    @Test
    @Config(qualifiers = "da-w320dp-h640dp-xhdpi")
    fun at200PercentTheLineWrapsBetweenItsPartsAndNothingIsCutOff() {
        show(state(ListKind.PLAIN, sharing = Sharing.Shared("Anna")), fontScale = 2f)
        val parts = listOf("Almindelig liste", "1 af 3", "Delt af Anna")
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        parts.forEach { text ->
            val node = compose.onNodeWithText(text)
            node.assertIsDisplayed()
            val layouts = mutableListOf<TextLayoutResult>()
            node
                .fetchSemanticsNode()
                .config[SemanticsActions.GetTextLayoutResult]
                .action
                ?.invoke(layouts) shouldBe true
            // not hasVisualOverflow: the semantics layout reports the offered width, wider than the text's box
            val layout = layouts.single()
            layout.didOverflowHeight shouldBe false
            (0 until layout.lineCount).forEach { line ->
                layout.isLineEllipsized(line) shouldBe false
                (layout.getLineRight(line) <= layout.size.width + 1) shouldBe true
            }
            (bounds(text).right <= root.right - px(Spacing.l) + 1) shouldBe true
        }
        // too long for one line: the last part starts below the first one
        (bounds(parts.last()).top >= bounds(parts.first()).bottom) shouldBe true
        assertTypeFirst(parts[0], parts[1], parts[2])
    }
}
