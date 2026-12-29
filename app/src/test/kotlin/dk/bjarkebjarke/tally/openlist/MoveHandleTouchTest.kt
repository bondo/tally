package dk.bjarkebjarke.tally.openlist

import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.lifecycle.SavedStateHandle
import dk.bjarkebjarke.tally.Sizes
import dk.bjarkebjarke.tally.Spacing
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.household.CurrentUser
import dk.bjarkebjarke.tally.domain.list.HandOrder
import dk.bjarkebjarke.tally.domain.list.ItemOrder
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.OpenOrder
import dk.bjarkebjarke.tally.domain.list.TallyList
import dk.bjarkebjarke.tally.itemsheet.ItemSheetViewModel
import dk.bjarkebjarke.tally.testing.FakeCurrentMembership
import dk.bjarkebjarke.tally.testing.FakeHouseholdDetails
import dk.bjarkebjarke.tally.testing.FakeItemOrders
import dk.bjarkebjarke.tally.testing.FakeItems
import dk.bjarkebjarke.tally.testing.FakeLastOpenedStore
import io.kotest.matchers.comparables.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant

// trace: M2-403 ITEM-08.5

private const val LONG = "Angel with trumpet and two small stars, gold-plated"

/**
 * M2-403 (issue #1892): where a finger lands on a row. All of the row's end, from the padding before the handle to the
 * row's edge and over its whole height, opens the handle's menu; the rest of the row edits the item.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en")
class MoveHandleTouchTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val items = FakeItems("sam")
    private val orders = FakeItemOrders()
    private val me = FakeCurrentMembership().apply { user = CurrentUser("sam", "h1") }
    private val model =
        OpenListViewModel(items, FakeLastOpenedStore(), me, FakeHouseholdDetails(), OpenListWork(orders = orders)) {
            9_000L
        }
    private val sheet = ItemSheetViewModel(items, { 9_000L }, SavedStateHandle())

    private fun show(
        sort: ItemOrder = ItemOrder.HAND,
        fontScale: Float = 2f,
    ) {
        RuntimeEnvironment.setFontScale(fontScale)
        val rows = listOf(LONG, "Bell").mapIndexed { i, name -> item(name, i + 1L) }
        val list =
            TallyList(
                "l1",
                ListKind.PLAIN,
                "Shop",
                "sam",
                null,
                Instant.EPOCH,
                Instant.EPOCH,
                rows.size,
                0,
                sort = sort,
            )
        items.seed(list, rows)
        orders.seed("l1", OpenOrder.ByHand(HandOrder(rows.map { it.id }, emptyMap())))
        compose.setContent {
            TallyTheme(false) {
                OpenListRoute(model, "l1", sheet, {}, {}, { _, _ -> }, { _, _ -> }, changingConfigurations = { true })
            }
        }
        compose.waitForIdle()
    }

    private fun item(
        name: String,
        at: Long,
    ) = ListItem(name, name, false, null, null, "sam", Instant.ofEpochSecond(at), Instant.ofEpochSecond(at), "sam")

    private fun row(name: String): DpRect =
        compose.onNode(hasText(name) and SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)).getBoundsInRoot()

    private fun touch(
        x: Dp,
        y: Dp,
    ) {
        val at = with(compose.density) { Offset(x.toPx(), y.toPx()) }
        compose.onRoot().performTouchInput {
            down(at)
            up()
        }
        compose.waitForIdle()
    }

    private fun opensTheMenu() {
        compose.onNodeWithText("Move to bottom").assertExists()
        compose.onNodeWithText("Edit item").assertDoesNotExist()
    }

    private fun opensTheSheet() {
        compose.onNodeWithText("Edit item").assertExists()
        compose.onNodeWithText("Move to bottom").assertDoesNotExist()
    }

    /** The left edge of the 48 dp square the handle's icon is in. */
    private fun square(row: DpRect) = row.right - Spacing.s - Sizes.minTouchTarget

    @Test
    fun `the long name makes the row taller than the handle's square`() {
        show()
        row(LONG).height shouldBeGreaterThan Sizes.minTouchTarget + Spacing.l
    }

    @Test
    fun `a tap at the very end of the row, at its top edge, opens the menu`() {
        show()
        val row = row(LONG)
        touch(row.right - 1.dp, row.top + 1.dp)
        opensTheMenu()
    }

    @Test
    fun `a tap at the very end of the row, at its bottom edge, opens the menu`() {
        show()
        val row = row(LONG)
        touch(row.right - 1.dp, row.bottom - 1.dp)
        opensTheMenu()
    }

    @Test
    fun `a tap above the handle's icon opens the menu`() {
        show()
        val row = row(LONG)
        touch(square(row) + Sizes.minTouchTarget / 2, row.top + 1.dp)
        opensTheMenu()
    }

    @Test
    fun `a tap in the padding before the handle opens the menu`() {
        show()
        val row = row(LONG)
        touch(square(row) - Spacing.s + 1.dp, row.top + row.height / 2)
        opensTheMenu()
    }

    @Test
    fun `a tap just before the handle's button edits`() {
        show()
        val row = row(LONG)
        touch(square(row) - Spacing.s - 1.dp, row.top + 1.dp)
        opensTheSheet()
    }

    @Test
    fun `a tap at the end of a one-line row at normal font opens the menu`() {
        show(fontScale = 1f)
        val row = row("Bell")
        touch(row.right - 1.dp, row.bottom - 1.dp)
        compose.onNodeWithText("Move to top").assertExists()
        compose.onNodeWithText("Edit item").assertDoesNotExist()
    }

    @Test
    fun `a tap on the name still edits`() {
        show()
        val name = compose.onNodeWithText(LONG, useUnmergedTree = true).getBoundsInRoot()
        touch(name.left + 1.dp, name.top + name.height / 2)
        opensTheSheet()
    }

    @Test
    fun `a tap at the end of a row without a handle edits`() {
        show(ItemOrder.KIND)
        val row = row(LONG)
        touch(row.right - 1.dp, row.top + 1.dp)
        opensTheSheet()
    }

    @Test
    fun `the whole end of the row is one button named for its item`() {
        show()
        val row = row(LONG)
        val handle = compose.onNodeWithContentDescription("Move $LONG")
        handle.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        handle.getBoundsInRoot() shouldBe DpRect(square(row) - Spacing.s, row.top, row.right, row.bottom)
    }
}
