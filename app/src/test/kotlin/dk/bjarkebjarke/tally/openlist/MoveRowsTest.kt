package dk.bjarkebjarke.tally.openlist

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.lifecycle.SavedStateHandle
import dk.bjarkebjarke.tally.Sizes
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
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant

// trace: M2-270.9.1 ITEM-08.5 ITEM-08.10
// trace: M2-270.9.2 ITEM-08.5 ITEM-08.10

private const val UNSEEN = '\u200B'

private fun item(
    name: String,
    at: Long,
    have: Boolean = false,
) = ListItem(name, name, have, null, null, "sam", Instant.ofEpochSecond(at), Instant.ofEpochSecond(at), "sam")

/**
 * M2-270.9.1 and .9.2: moving an item without dragging, from the menu of the handle at the end of its row or as an
 * action of the row, with the new number said and the row kept in view.
 */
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
    private var restoration: StateRestorationTester? = null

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
        val content: @Composable () -> Unit = {
            inputMode = LocalInputModeManager.current
            TallyTheme(false) {
                colour(MaterialTheme.colorScheme.primary.toArgb())
                OpenListRoute(model, "l1", sheet, {}, {}, { _, _ -> }, { _, _ -> }, changingConfigurations = { true })
            }
        }
        restoration?.setContent(content) ?: compose.setContent(content)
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

    private fun rowActions(name: String) =
        compose
            .onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions) and hasText(name))
            .fetchSemanticsNode()
            .config[SemanticsActions.CustomActions]

    private fun liveRegion(
        what: String,
        said: (List<String>) -> Boolean,
    ) = SemanticsMatcher("live region $what") {
        it.config.getOrNull(SemanticsProperties.LiveRegion) != null &&
            said(it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty())
    }

    private fun says(text: String) =
        compose
            .onNode(
                liveRegion("says $text") { said -> said.map { it.trimEnd(UNSEEN) } == listOf(text) },
            ).assertExists()

    private fun announced() =
        compose
            .onNode(liveRegion("of a move") { said -> said.any { it.isNotEmpty() } })
            .fetchSemanticsNode()
            .config[SemanticsProperties.ContentDescription]
            .single()

    private fun rowId(name: String) =
        compose
            .onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions) and hasText(name))
            .fetchSemanticsNode()
            .id

    private fun act(
        name: String,
        action: String,
    ) {
        compose.runOnIdle { rowActions(name).first { it.label == action }.action() }
        compose.waitForIdle()
        apply(orders.moved.last().second)
    }

    private fun saysNothing(name: String) =
        compose.onNode(liveRegion("about $name") { said -> said.any { it.startsWith(name) } }).assertDoesNotExist()

    private fun numbered(numbers: IntRange) = numbers.map { item("Item $it", it.toLong()) }

    @Test
    fun `the row has the possible moves as its own actions, none by name or on a lone row`() {
        show()
        rowActions("Apple").map { it.label } shouldContainExactly listOf("Move down", "Move to bottom")
        rowActions("Bread").map { it.label } shouldContainExactly
            listOf("Move to top", "Move up", "Move down", "Move to bottom")
        rowActions("Cheese").map { it.label } shouldContainExactly listOf("Move to top", "Move up")
        items.seed(shown.copy(sort = ItemOrder.KIND), three)
        compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions)).assertCountEquals(0)
        items.seed(shown.copy(itemCount = 1), three.take(1))
        compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions)).assertCountEquals(0)
    }

    @Test
    fun `an action of the row moves it and says its new number`() {
        show()
        saysNothing("Cheese")
        compose.runOnIdle { rowActions("Cheese").first { it.label == "Move up" }.action() }
        compose.waitForIdle()
        apply(orders.moved.single().second)
        shownNames() shouldContainExactly listOf("Apple", "Cheese", "Bread")
        says("Cheese, 2 of 3")
    }

    @Test
    fun `each move of the menu says the new number`() {
        show()
        val moves =
            listOf("Move up" to 1, "Move down" to 2, "Move to bottom" to 3, "Move to top" to 1)
        for ((entry, number) in moves) {
            tap("Bread")
            choose(entry)
            says("Bread, $number of 3")
        }
    }

    @Test
    fun `with a filter on the number counts the rows shown`() {
        show()
        compose.onNodeWithText("Missing").performClick()
        compose.waitForIdle()
        tap("Cheese")
        choose("Move up")
        says("Cheese, 1 of 2")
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

    // A label with nothing in it fails the accessibility check of the tests on a device (SpeakableTextPresentCheck)
    @Test
    fun `no node has a blank label, before a move and after its words are gone`() {
        val blank =
            SemanticsMatcher("has a blank label") { node ->
                node.config.getOrNull(SemanticsProperties.ContentDescription)?.any(String::isBlank) == true
            }

        fun none() = compose.onAllNodes(blank, useUnmergedTree = true).assertCountEquals(0)
        show()
        none()
        act("Cheese", "Move up")
        none()
        compose.mainClock.advanceTimeBy(10_000)
        compose.waitForIdle()
        none()
    }

    @Test
    fun `the announcement takes no room above the summary`() {
        show()
        val quiet = compose.onNode(liveRegion("that says nothing") { it.isEmpty() }).getBoundsInRoot()
        val summary = compose.onNodeWithText("1 of 3").getBoundsInRoot()
        (summary.top < quiet.bottom) shouldBe true
    }

    @Test
    fun `a row moved off the screen is scrolled to`() {
        show(rows = numbered(10..40))
        tap("Item 12") // not the first row in view, which the list would follow by itself
        choose("Move to bottom")
        compose.onNodeWithText("Item 12").assertIsDisplayed()
    }

    @Test
    fun `a move already shown does not scroll back to the row when the screen is made again`() {
        val saved = StateRestorationTester(compose).also { restoration = it }
        show(rows = numbered(10..40))
        tap("Item 12")
        choose("Move to bottom")
        compose.onNodeWithTag(OPEN_LIST_ITEMS_TAG).performScrollToIndex(0)
        saved.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        compose.onNodeWithText("Item 10").assertIsDisplayed()
        compose.onNodeWithText("Item 12").assertDoesNotExist()
    }

    @Test
    fun `a row moved off the screen stays the same node, so TalkBack stays on it`() {
        show(rows = numbered(10..40))
        val before = rowId("Item 12")
        for (action in listOf("Move to bottom", "Move to top", "Move to bottom")) {
            act("Item 12", action)
            compose.onNodeWithText("Item 12").assertIsDisplayed()
            rowId("Item 12") shouldBe before
        }
    }

    @Test
    fun `the same words for a new move are said again`() {
        show()
        act("Cheese", "Move up")
        val first = announced()
        orders.seed("l1", OpenOrder.ByHand(HandOrder(start, emptyMap()))) // someone else puts it back
        placed.clear()
        compose.waitForIdle()
        act("Cheese", "Move up")
        says("Cheese, 2 of 3")
        announced() shouldNotBe first
    }

    @Test
    fun `a moved row is scrolled to also when another change lands it elsewhere`() {
        show(rows = numbered(10..40))
        tap("Item 12")
        compose.onNodeWithText("Move to bottom").performClick()
        compose.waitForIdle()
        val others = start - "Item 12"
        orders.seed("l1", OpenOrder.ByHand(HandOrder(others.dropLast(1) + "Item 12" + others.last(), emptyMap())))
        compose.mainClock.advanceTimeBy(5_000)
        compose.waitForIdle()
        compose.onNodeWithText("Item 12").assertIsDisplayed()
    }

    @Test
    fun `what was said of a move is gone after a while, and not said again when the screen is made again`() {
        val saved = StateRestorationTester(compose).also { restoration = it }
        show()
        act("Cheese", "Move up")
        says("Cheese, 2 of 3")
        compose.mainClock.advanceTimeBy(10_000)
        compose.waitForIdle()
        saysNothing("Cheese")
        saved.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        saysNothing("Cheese")
    }

    private fun row(name: String) =
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions) and hasText(name))

    @Test
    @Config(qualifiers = "en-h900dp")
    fun `a move of a row wholly in view does not scroll`() {
        show(rows = numbered(10..40))
        val first = row("Item 10").getBoundsInRoot().top
        act("Item 12", "Move down")
        row("Item 10").getBoundsInRoot().top shouldBe first
    }

    @Test
    fun `a move that leaves the row partly out of view brings it wholly in view`() {
        show(rows = numbered(10..40))
        // The room under the rows is kept free for the Add item button
        val end = compose.onNodeWithTag(OPEN_LIST_ITEMS_TAG).getBoundsInRoot().bottom - Sizes.fab * 2
        val last =
            (10..40).last {
                val node = compose.onAllNodes(hasText("Item $it"))
                node.fetchSemanticsNodes().isNotEmpty() && row("Item $it").getBoundsInRoot().bottom <= end
            }
        act("Item $last", "Move down")
        row("Item $last").getBoundsInRoot().bottom shouldBeLessThanOrEqualTo end
    }

    @Test
    fun `a move of a row cut by the top edge brings it wholly in view`() {
        show(rows = numbered(10..40))
        compose.onNodeWithTag(OPEN_LIST_ITEMS_TAG).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 20f) }
        act("Item 10", "Move down")
        row("Item 10").getBoundsInRoot().height shouldBeGreaterThanOrEqualTo Sizes.listRowMin
    }

    @Test
    fun `only the row last moved is kept when it is off the screen`() {
        show(rows = numbered(10..40))
        act("Item 11", "Move down")
        act("Item 13", "Move down")
        compose.onNodeWithTag(OPEN_LIST_ITEMS_TAG).performScrollToIndex(30)
        compose.waitForIdle()
        compose.onNodeWithText("Item 11").assertDoesNotExist()
        compose.onNodeWithText("Item 13").assertExists()
    }

    @Test
    @Config(qualifiers = "da")
    fun `at 200 percent in Danish the name wraps before the handle, and a move is offered and said`() {
        RuntimeEnvironment.setFontScale(2f)
        val long = "Engel med trompet og to små stjerner, forgyldt"
        show(rows = listOf(item(long, 1), item("Mælk", 2)))
        val bounds = compose.onNodeWithContentDescription("Flyt $long").getBoundsInRoot()
        bounds.width shouldBeGreaterThanOrEqualTo 48.dp
        compose.onNodeWithText(long, useUnmergedTree = true).getBoundsInRoot().right shouldBeLessThanOrEqualTo
            bounds.left
        rowActions("Mælk").map { it.label } shouldContainExactly listOf("Flyt øverst", "Flyt op")
        compose.onNodeWithContentDescription("Flyt Mælk").performClick()
        compose.waitForIdle()
        for (entry in listOf("Flyt øverst", "Flyt op")) compose.onNodeWithText(entry).assertIsDisplayed()
        compose.onNodeWithText("Flyt op").performClick()
        compose.waitForIdle()
        orders.moved.size shouldBe 1
        says("Mælk, 1 af 2")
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
        // A semantics click leaves no ripple on the handle, which would tint the icon while it fades (#1879)
        handle("Bread").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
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
    fun `the handle of the moved row keeps the focus, and the row stays in view`() {
        show(rows = numbered(10..40))
        compose.runOnIdle { inputMode.requestInputMode(InputMode.Keyboard) } // a keyboard or a switch, not a finger
        handle("Item 10").requestFocus()
        val moves =
            listOf("Move to bottom" to (11..40) + 10, "Move to top" to (10..40).toList())
        for ((entry, numbers) in moves) {
            handle("Item 10").performSemanticsAction(SemanticsActions.OnClick)
            compose.waitForIdle()
            compose.onNodeWithText(entry).performSemanticsAction(SemanticsActions.OnClick)
            compose.waitForIdle()
            apply(orders.moved.last().second)
            shownNames() shouldContainExactly numbers.map { "Item $it" }
            compose.onNodeWithText("Item 10").assertIsDisplayed()
            handle("Item 10").assertIsFocused()
        }
    }
}
