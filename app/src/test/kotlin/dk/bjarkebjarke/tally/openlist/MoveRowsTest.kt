package dk.bjarkebjarke.tally.openlist

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.lifecycle.SavedStateHandle
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.household.CurrentUser
import dk.bjarkebjarke.tally.domain.list.HandMove
import dk.bjarkebjarke.tally.domain.list.HandOrder
import dk.bjarkebjarke.tally.domain.list.ItemOrder
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.OpenOrder
import dk.bjarkebjarke.tally.domain.list.OrderMove
import dk.bjarkebjarke.tally.domain.list.TallyList
import dk.bjarkebjarke.tally.itemsheet.ItemSheetViewModel
import dk.bjarkebjarke.tally.testing.FakeCurrentMembership
import dk.bjarkebjarke.tally.testing.FakeHouseholdDetails
import dk.bjarkebjarke.tally.testing.FakeItemOrders
import dk.bjarkebjarke.tally.testing.FakeItems
import dk.bjarkebjarke.tally.testing.FakeLastOpenedStore
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.comparables.shouldBeGreaterThanOrEqualTo
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant

// trace: M2-270.9.1 ITEM-08.5 ITEM-08.10

private fun item(
    name: String,
    at: Long,
    have: Boolean = false,
) = ListItem(name, name, have, null, null, "sam", Instant.ofEpochSecond(at), Instant.ofEpochSecond(at), "sam")

/** M2-270.9.1: moving an item without dragging, from the menu of the handle at the end of its row. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en")
class MoveRowsTest {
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

    private val three = listOf(item("Apple", 1), item("Bread", 2, have = true), item("Cheese", 3))
    private val placed = mutableMapOf<String, String>()
    private var start = three.map { it.id }
    private lateinit var inputMode: InputModeManager
    private lateinit var shown: TallyList

    private fun show(
        rows: List<ListItem> = three,
        sort: ItemOrder = ItemOrder.HAND,
        schema: Long = 1,
        order: OpenOrder? = null,
        colour: (Int) -> Unit = {},
    ) {
        start = rows.map { it.id }
        shown =
            TallyList(
                "l1",
                ListKind.PLAIN,
                "Shop",
                "sam",
                null,
                Instant.EPOCH,
                Instant.EPOCH,
                rows.size,
                1,
                schemaVersion = schema,
                sort = sort,
            )
        items.seed(shown, rows)
        orders.seed("l1", order ?: OpenOrder.ByHand(HandOrder(start, emptyMap())))
        compose.setContent {
            inputMode = LocalInputModeManager.current
            TallyTheme(false) {
                colour(MaterialTheme.colorScheme.primary.toArgb())
                OpenListRoute(model, "l1", sheet, {}, {}, { _, _ -> }, { _, _ -> })
            }
        }
        compose.waitForIdle()
    }

    private fun shownNames() = (model.uiState.value as OpenListUiState.Loaded).rows.map { it.name }

    private fun apply(move: HandMove) {
        placed.keys.removeAll(move.takeOut)
        placed.putAll(move.places)
        orders.seed("l1", OpenOrder.ByHand(HandOrder(start, placed.toMap())))
        compose.waitForIdle()
    }

    private fun handle(name: String) = compose.onNodeWithContentDescription("Move $name")

    private fun hasNoHandle(name: String) = handle(name).assertDoesNotExist()

    private fun tap(name: String) {
        handle(name).performClick()
        compose.waitForIdle()
    }

    private fun choose(entry: String) {
        compose.onNodeWithText(entry).performClick()
        compose.waitForIdle()
        apply(orders.moved.last().second)
    }

    private fun offered() =
        listOf("Move to top", "Move up", "Move down", "Move to bottom").filter {
            compose
                .onAllNodes(hasText(it))
                .fetchSemanticsNodes()
                .isNotEmpty()
        }

    @Test
    fun `each row of a list in My order has a handle of at least 48 dp`() {
        show()
        for (name in listOf("Apple", "Bread", "Cheese")) {
            val bounds = handle(name).getBoundsInRoot()
            bounds.width shouldBeGreaterThanOrEqualTo 48.dp
            bounds.height shouldBeGreaterThanOrEqualTo 48.dp
        }
    }

    @Test
    fun `no handle by name, when read-only, without the order or on the only row`() {
        show(sort = ItemOrder.KIND)
        hasNoHandle("Apple")
        items.seed(shown.copy(sort = ItemOrder.HAND, schemaVersion = 99), three)
        hasNoHandle("Apple")
        orders.seed("l1", OpenOrder.NoDocument)
        items.seed(shown.copy(sort = ItemOrder.HAND), three)
        hasNoHandle("Apple")
        orders.seed("l1", OpenOrder.ByHand(HandOrder(start, emptyMap())))
        handle("Apple").assertExists()
        items.seed(shown.copy(sort = ItemOrder.HAND, itemCount = 1), three.take(1))
        hasNoHandle("Apple")
    }

    @Test
    fun `the handle is in the primary colour only while its menu is open`() {
        var primary = 0
        show(colour = { primary = it })

        fun inPrimary() =
            handle("Bread").captureToImage().let { image ->
                IntArray(image.width * image.height).also { image.readPixels(it) }.count { it == primary }
            }
        inPrimary() shouldBe 0
        tap("Bread")
        inPrimary() shouldBeGreaterThan 0
        compose.onNodeWithText("Move up").performClick()
        compose.waitForIdle()
        inPrimary() shouldBe 0
    }

    @Test
    fun `the menu offers what is possible for a middle row, the last and the first`() {
        show()
        tap("Bread")
        offered() shouldContainExactly listOf("Move to top", "Move up", "Move down", "Move to bottom")
        compose.onNodeWithText("Move up").performClick()
        compose.waitForIdle()
        offered().shouldBeEmpty() // the menu closes after a move, before the order answers
        tap("Cheese")
        offered() shouldContainExactly listOf("Move to top", "Move up")
        choose("Move up")
        shownNames() shouldContainExactly listOf("Apple", "Cheese", "Bread")
        tap("Apple")
        offered() shouldContainExactly listOf("Move down", "Move to bottom")
        choose("Move down")
        shownNames() shouldContainExactly listOf("Cheese", "Apple", "Bread")
    }

    @Test
    fun `a filter takes the handle of a lone row away, and a move passes the hidden items`() {
        show()
        compose.onNodeWithText("Have").performClick()
        hasNoHandle("Bread")
        compose.onNodeWithText("Missing").performClick()
        compose.waitForIdle()
        tap("Cheese")
        choose("Move up")
        shownNames() shouldContainExactly listOf("Cheese", "Apple")
        compose.onNodeWithText("Missing").performClick()
        compose.waitForIdle()
        shownNames() shouldContainExactly listOf("Cheese", "Apple", "Bread")
    }

    @Test
    fun `the handle of the moved row keeps the focus`() {
        show(rows = (10..12).map { item("Item $it", it.toLong()) })
        compose.runOnIdle { inputMode.requestInputMode(InputMode.Keyboard) } // a keyboard or a switch, not a finger
        handle("Item 10").requestFocus()
        val moves =
            listOf("Move to bottom" to listOf("11", "12", "10"), "Move to top" to listOf("10", "11", "12"))
        for ((entry, numbers) in moves) {
            handle("Item 10").performSemanticsAction(SemanticsActions.OnClick)
            compose.waitForIdle()
            compose.onNodeWithText(entry).performSemanticsAction(SemanticsActions.OnClick)
            compose.waitForIdle()
            apply(orders.moved.last().second)
            shownNames() shouldContainExactly numbers.map { "Item $it" }
            handle("Item 10").assertIsFocused()
        }
    }
}
