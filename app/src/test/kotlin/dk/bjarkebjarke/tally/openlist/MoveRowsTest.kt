package dk.bjarkebjarke.tally.openlist

import androidx.activity.ComponentActivity
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getBoundsInRoot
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
import io.kotest.matchers.comparables.shouldBeLessThanOrEqualTo
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant

// trace: M2-270.9 ITEM-08.5 ITEM-08.10

private fun item(
    name: String,
    at: Long,
    have: Boolean = false,
) = ListItem(name, name, have, null, null, "sam", Instant.ofEpochSecond(at), Instant.ofEpochSecond(at), "sam")

/** M2-270.9: moving an item without dragging, from the handle's menu and as actions of its row. */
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

    private fun show(
        rows: List<ListItem> = three,
        sort: ItemOrder = ItemOrder.HAND,
        schema: Long = 1,
        order: OpenOrder? = null,
    ) {
        start = rows.map { it.id }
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
                1,
                schemaVersion = schema,
                sort = sort,
            )
        items.seed(list, rows)
        orders.seed("l1", order ?: OpenOrder.ByHand(HandOrder(start, emptyMap())))
        compose.setContent {
            inputMode = LocalInputModeManager.current
            TallyTheme(false) { OpenListRoute(model, "l1", sheet, {}, {}, { _, _ -> }, { _, _ -> }) }
        }
        compose.waitForIdle()
    }

    private fun shownNames() = (model.uiState.value as OpenListUiState.Loaded).rows.map { it.name }

    /** What the server's copy shows after [move]. */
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
                .onAllNodes(
                    androidx.compose.ui.test
                        .hasText(it),
                ).fetchSemanticsNodes()
                .isNotEmpty()
        }

    private fun rowActions(name: String) =
        compose
            .onNode(
                SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions) and
                    androidx.compose.ui.test
                        .hasText(name),
            ).fetchSemanticsNode()
            .config[SemanticsActions.CustomActions]

    private fun says(text: String) =
        compose
            .onNode(
                SemanticsMatcher("live region says $text") {
                    it.config.getOrNull(SemanticsProperties.LiveRegion) != null &&
                        it.config.getOrNull(SemanticsProperties.ContentDescription) == listOf(text)
                },
            ).assertExists()

    private fun saysNothing(name: String) =
        compose
            .onNode(
                SemanticsMatcher("live region about $name") {
                    it.config.getOrNull(SemanticsProperties.LiveRegion) != null &&
                        it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { said ->
                            said.startsWith(name)
                        }
                },
            ).assertDoesNotExist()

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
    fun `a list by name has no handles`() {
        show(sort = ItemOrder.KIND)
        hasNoHandle("Apple")
    }

    @Test
    fun `a read-only list has no handles`() {
        show(schema = 99)
        hasNoHandle("Apple")
    }

    @Test
    fun `a list whose order is not on the phone has no handles`() {
        show(order = OpenOrder.NoDocument)
        hasNoHandle("Apple")
    }

    @Test
    fun `the only item has no handle`() {
        show(rows = listOf(item("Apple", 1)))
        hasNoHandle("Apple")
    }

    @Test
    fun `a filter that leaves one row takes its handle away`() {
        show()
        compose.onNodeWithText("Have").performClick()
        compose.waitForIdle()
        hasNoHandle("Bread")
    }

    @Test
    fun `the menu offers what is possible for a middle row, the first and the last`() {
        show()
        tap("Bread")
        offered() shouldContainExactly listOf("Move to top", "Move up", "Move down", "Move to bottom")
        compose.onNodeWithText("Move up").performClick()
        compose.waitForIdle()
        offered().shouldBeEmpty() // the menu closes after a move
        tap("Apple")
        offered() shouldContainExactly listOf("Move down", "Move to bottom")
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
    }

    @Test
    fun `the last row can only go up`() {
        show()
        tap("Cheese")
        offered() shouldContainExactly listOf("Move to top", "Move up")
    }

    @Test
    fun `each move of the menu moves the row and says its new number`() {
        show()
        tap("Bread")
        choose("Move up")
        shownNames() shouldContainExactly listOf("Bread", "Apple", "Cheese")
        says("Bread, 1 of 3")
        tap("Bread")
        choose("Move down")
        shownNames() shouldContainExactly listOf("Apple", "Bread", "Cheese")
        says("Bread, 2 of 3")
        tap("Bread")
        choose("Move to bottom")
        shownNames() shouldContainExactly listOf("Apple", "Cheese", "Bread")
        says("Bread, 3 of 3")
        tap("Bread")
        choose("Move to top")
        shownNames() shouldContainExactly listOf("Bread", "Apple", "Cheese")
        says("Bread, 1 of 3")
    }

    @Test
    fun `the row has the possible moves as its own actions`() {
        show()
        rowActions("Apple").map { it.label } shouldContainExactly listOf("Move down", "Move to bottom")
        rowActions("Bread").map { it.label } shouldContainExactly
            listOf("Move to top", "Move up", "Move down", "Move to bottom")
        compose.runOnIdle { rowActions("Cheese").first { it.label == "Move up" }.action() }
        compose.waitForIdle()
        apply(orders.moved.single().second)
        shownNames() shouldContainExactly listOf("Apple", "Cheese", "Bread")
        says("Cheese, 2 of 3")
    }

    @Test
    fun `with a filter on a move passes the hidden items and counts the rows shown`() {
        show()
        compose.onNodeWithText("Missing").performClick()
        compose.waitForIdle()
        tap("Cheese")
        choose("Move up")
        shownNames() shouldContainExactly listOf("Cheese", "Apple")
        says("Cheese, 1 of 2")
        compose.onNodeWithText("Missing").performClick()
        compose.waitForIdle()
        shownNames() shouldContainExactly listOf("Cheese", "Apple", "Bread")
    }

    @Test
    fun `a move that is not written says nothing`() {
        orders.moveAnswer = OrderMove.Failed
        show()
        tap("Bread")
        compose.onNodeWithText("Move up").performClick()
        compose.waitForIdle()
        saysNothing("Bread")
    }

    @Test
    fun `a row moved off the screen is scrolled to`() {
        show(rows = (10..40).map { item("Item $it", it.toLong()) })
        tap("Item 12") // not the first row in view, which the list would follow by itself
        choose("Move to bottom")
        compose.onNodeWithText("Item 12").assertIsDisplayed()
    }

    @Test
    fun `the handle of the moved row keeps the focus, and the row stays in view`() {
        show(rows = (10..40).map { item("Item $it", it.toLong()) })
        compose.runOnIdle { inputMode.requestInputMode(InputMode.Keyboard) } // a keyboard or a switch, not a finger
        handle("Item 10").requestFocus()
        for (entry in listOf("Move to bottom", "Move to top")) {
            handle("Item 10").performSemanticsAction(SemanticsActions.OnClick)
            compose.waitForIdle()
            compose.onNodeWithText(entry).performSemanticsAction(SemanticsActions.OnClick)
            compose.waitForIdle()
            apply(orders.moved.last().second)
            compose.onNodeWithText("Item 10").assertIsDisplayed()
            handle("Item 10").assertIsFocused()
        }
    }

    @Test
    @Config(qualifiers = "da")
    fun `at 200 percent in Danish the name wraps before the handle, which keeps its size`() {
        RuntimeEnvironment.setFontScale(2f)
        val long = "Engel med trompet og to små stjerner, forgyldt"
        show(rows = listOf(item(long, 1), item("Mælk", 2)))
        val bounds = compose.onNodeWithContentDescription("Flyt $long").getBoundsInRoot()
        bounds.width shouldBeGreaterThanOrEqualTo 48.dp
        compose.onNodeWithText(long, useUnmergedTree = true).getBoundsInRoot().right shouldBeLessThanOrEqualTo
            bounds.left
        compose.onNodeWithContentDescription("Flyt Mælk").performClick()
        compose.waitForIdle()
        for (entry in listOf("Flyt øverst", "Flyt op")) compose.onNodeWithText(entry).assertIsDisplayed()
        compose.onNodeWithText("Flyt op").performClick()
        compose.waitForIdle()
        orders.moved.size shouldBe 1
        says("Mælk, 1 af 2")
    }
}
