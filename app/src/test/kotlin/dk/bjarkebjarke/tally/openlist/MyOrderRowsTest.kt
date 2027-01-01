package dk.bjarkebjarke.tally.openlist

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.lifecycle.SavedStateHandle
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.household.CurrentUser
import dk.bjarkebjarke.tally.domain.list.HandOrder
import dk.bjarkebjarke.tally.domain.list.ItemOrder
import dk.bjarkebjarke.tally.domain.list.ItemOrders
import dk.bjarkebjarke.tally.domain.list.Items
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.OpenList
import dk.bjarkebjarke.tally.domain.list.OpenOrder
import dk.bjarkebjarke.tally.domain.list.OrderChoice
import dk.bjarkebjarke.tally.domain.list.TallyList
import dk.bjarkebjarke.tally.itemsheet.ItemSheetViewModel
import dk.bjarkebjarke.tally.testing.FakeCurrentMembership
import dk.bjarkebjarke.tally.testing.FakeHouseholdDetails
import dk.bjarkebjarke.tally.testing.FakeItemOrders
import dk.bjarkebjarke.tally.testing.FakeItems
import dk.bjarkebjarke.tally.testing.FakeLastOpenedStore
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant

// trace: M2-270.8.1 ITEM-08.1 ITEM-08.6 ITEM-08.11
// trace: M2-270.8.2 ITEM-08.1 ITEM-08.2 ITEM-08.3 ITEM-08.8 ITEM-08.11
// trace: M2-270.8.3 ITEM-08.2

private fun item(
    name: String,
    at: Long,
    have: Boolean = false,
) = ListItem(name, name, have, null, null, "sam", Instant.ofEpochSecond(at), Instant.ofEpochSecond(at), "sam")

private val rows = listOf(item("Apple", 1), item("Bread", 2, have = true), item("Cheese", 3))

/** My order: Cheese, Apple, Bread. */
private val byHand = OpenOrder.ByHand(HandOrder(listOf("Cheese", "Apple", "Bread"), emptyMap()))

/** M2-270.8.1 and .8.2: the open list shown in My order, and the choice of it, over the fakes. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE) // real text measurement
@Config(qualifiers = "en")
class MyOrderRowsTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val items = FakeItems("sam")
    private val orders = FakeItemOrders()

    /** While set, a choice of My order never answers, as a first start that waits for the server. */
    private var hangs = false
    private var cancelled = 0
    private val waiting =
        object : ItemOrders by orders {
            override suspend fun choose(
                listId: String,
                order: ItemOrder,
            ): OrderChoice {
                if (!hangs || order != ItemOrder.HAND) return orders.choose(listId, order)
                try {
                    awaitCancellation()
                } finally {
                    cancelled++
                }
            }
        }
    private val me = FakeCurrentMembership().apply { user = CurrentUser("sam", "h1") }
    private val model =
        OpenListViewModel(items, FakeLastOpenedStore(), me, FakeHouseholdDetails(), OpenListWork(orders = waiting)) {
            9_000L
        }
    private val sheet = ItemSheetViewModel(items, { 9_000L }, SavedStateHandle())

    private fun show(
        sort: ItemOrder = ItemOrder.KIND,
        kind: ListKind = ListKind.PLAIN,
        schema: Long = 1,
        unconfirmed: Set<String> = emptySet(),
        sharedWith: String? = null,
    ) {
        items.seed(list(sort, kind, schema, sharedWith), rows, unconfirmed)
        compose.setContent {
            TallyTheme(false) { OpenListRoute(model, "l1", sheet, {}, {}, { _, _ -> }, { _, _ -> }) }
        }
        compose.waitForIdle()
    }

    private fun list(
        sort: ItemOrder,
        kind: ListKind = ListKind.PLAIN,
        schema: Long = 1,
        sharedWith: String? = null,
    ) = TallyList(
        "l1",
        kind,
        "Shop",
        "sam",
        sharedWith,
        Instant.EPOCH,
        Instant.EPOCH,
        rows.size,
        1,
        schemaVersion = schema,
        sort = sort,
    )

    /** The route over [from], with an order port that never answers, as the real one while the copy has no list. */
    private fun showWithNoOrder(
        from: Items,
        onBack: () -> Unit = {},
    ): OpenListViewModel {
        val silent =
            object : ItemOrders by orders {
                override fun open(listId: String) = flow<OpenOrder> { awaitCancellation() }
            }
        val work = OpenListWork(orders = silent)
        val unanswered = OpenListViewModel(from, FakeLastOpenedStore(), me, FakeHouseholdDetails(), work) { 9_000L }
        compose.setContent {
            TallyTheme(false) { OpenListRoute(unanswered, "l1", sheet, onBack, {}, { _, _ -> }, { _, _ -> }) }
        }
        compose.waitForIdle()
        return unanswered
    }

    private fun shownNames() = (model.uiState.value as OpenListUiState.Loaded).rows.map { it.name }

    private fun click(text: String) {
        compose.onNodeWithText(text).performClick()
        compose.waitForIdle()
    }

    private fun says(text: String) = compose.onNodeWithText(text).assertIsDisplayed()

    private fun openMenu() {
        compose.onNodeWithContentDescription("List menu").performClick()
        compose.waitForIdle()
    }

    private fun openDialog() {
        openMenu()
        click("Sort order")
    }

    private fun saysNot(text: String) = compose.onNodeWithText(text).assertDoesNotExist()

    @Test
    fun `a list in My order shows its rows in that order`() {
        orders.seed("l1", byHand)
        show(ItemOrder.HAND)
        shownNames() shouldContainExactly listOf("Cheese", "Apple", "Bread")
    }

    @Test
    fun `an add the server has not confirmed is last in My order`() {
        orders.seed("l1", OpenOrder.ByHand(HandOrder(listOf("Bread"), emptyMap())))
        show(ItemOrder.HAND, unconfirmed = setOf("Apple"))
        shownNames() shouldContainExactly listOf("Bread", "Cheese", "Apple")
    }

    @Test
    fun `a filter in My order keeps the order of the rows it lets through`() {
        orders.seed("l1", byHand)
        show(ItemOrder.HAND)
        click("Missing")
        shownNames() shouldContainExactly listOf("Cheese", "Apple")
    }

    @Test
    fun `a list by name ignores an order document`() {
        orders.seed("l1", byHand)
        show(ItemOrder.KIND)
        shownNames() shouldContainExactly listOf("Apple", "Bread", "Cheese")
    }

    @Test
    fun `a list in My order whose document the phone never got is by name`() {
        orders.seed("l1", OpenOrder.NoDocument)
        show(ItemOrder.HAND)
        shownNames() shouldContainExactly listOf("Apple", "Bread", "Cheese")
    }

    @Test
    fun `a list in My order waits for its order before it shows rows`() {
        show(ItemOrder.HAND) // the order's flow still says Today, which beside a HAND list means loading
        model.uiState.value shouldBe OpenListUiState.Loading
        orders.seed("l1", byHand)
        compose.waitForIdle()
        shownNames() shouldContainExactly listOf("Cheese", "Apple", "Bread")
    }

    @Test
    fun `choosing My order keeps the rows on screen until the order is read`() {
        show(ItemOrder.KIND)
        orders.seed("l1", OpenOrder.Loading)
        items.seed(list(ItemOrder.HAND), rows + item("Dates", 4))
        compose.waitForIdle()
        // Not even a row added meanwhile: today's order shown here would draw it
        shownNames() shouldContainExactly listOf("Apple", "Bread", "Cheese")
        says("Apple")
        orders.seed("l1", byHand)
        compose.waitForIdle()
        shownNames() shouldContainExactly listOf("Cheese", "Apple", "Bread", "Dates")
    }

    @Test
    fun `a list not on the phone says so before its order answers`() {
        val unread =
            object : Items by items {
                override fun open(listId: String) = flowOf<OpenList>(OpenList.Loading)
            }
        showWithNoOrder(unread).uiState.value shouldBe OpenListUiState.NotOnPhone
    }

    @Test
    fun `a removed list is left before its order answers`() {
        var backs = 0
        showWithNoOrder(items) { backs++ } // nothing seeded: the list is not there
        backs shouldBe 1
    }

    @Test
    fun `a read-only list is shown in My order without the choice`() {
        orders.seed("l1", byHand)
        show(ItemOrder.HAND, schema = 99)
        shownNames() shouldContainExactly listOf("Cheese", "Apple", "Bread")
        openMenu()
        saysNot("Sort order")
    }

    @Test
    fun `a collection nobody set to My order is by release year`() {
        val films = listOf(rows[0].copy(releaseYear = 2001), rows[1].copy(releaseYear = 1999))
        items.seed(list(ItemOrder.KIND, ListKind.COLLECTION), films)
        orders.seed("l1", byHand)
        compose.setContent {
            TallyTheme(false) { OpenListRoute(model, "l1", sheet, {}, {}, { _, _ -> }, { _, _ -> }) }
        }
        compose.waitForIdle()
        shownNames() shouldContainExactly listOf("Bread", "Apple")
    }

    @Test
    fun `the dialog marks the current order, and a collection sorts by release year`() {
        orders.seed("l1", byHand)
        show(ItemOrder.HAND, ListKind.COLLECTION)
        openMenu()
        says("My order") // under the menu's entry
        click("Sort order")
        compose.onNodeWithText("By release year").assertIsNotSelected()
        compose.onNodeWithText("My order", substring = true).assertIsSelected()
        saysNot("By name")
        says("Move items with the handle at the end of each row. New items go last.")
        saysNot("The sort order is the same for everyone who can see this list.")
    }

    @Test
    fun `By name is marked by name, My order also before its document is on the phone`() {
        show()
        openDialog()
        compose.onNodeWithText("By name").assertIsSelected()
        click("Cancel")
        orders.seed("l1", OpenOrder.NoDocument)
        items.seed(list(ItemOrder.HAND), rows)
        openDialog()
        compose.onNodeWithText("My order", substring = true).assertIsSelected()
    }

    @Test
    fun `choosing My order on a shared list closes the dialog and says who it applies to`() {
        show(sharedWith = "h1")
        openDialog()
        says("The sort order is the same for everyone who can see this list.")
        click("My order")
        compose.onNodeWithTag(SORT_ORDER_DIALOG_TAG).assertDoesNotExist()
        orders.chosen shouldContainExactly listOf("l1" to ItemOrder.HAND)
        says("“My order” applies to everyone who can see this list")
    }

    @Test
    fun `My order on a private list says nothing, and a newer choice takes an older message away`() {
        show()
        openDialog()
        click("My order")
        saysNot("“My order” applies to everyone who can see this list")
        items.seed(list(ItemOrder.KIND, sharedWith = "h1"), rows)
        openDialog()
        click("My order")
        says("“My order” applies to everyone who can see this list")
        openDialog()
        click("By name")
        saysNot("“My order” applies to everyone who can see this list")
        orders.chosen.map { it.second } shouldContainExactly listOf(ItemOrder.HAND, ItemOrder.HAND, ItemOrder.KIND)
    }

    @Test
    fun `a first choice the phone cannot make says that it needs a connection`() {
        orders.answer = OrderChoice.NeedsConnection
        show(sharedWith = "h1")
        openDialog()
        click("My order")
        says("This needs a connection: the whole list is not on this phone yet")
        saysNot("“My order” applies to everyone who can see this list")
        orders.answer = OrderChoice.Failed
        openDialog()
        click("My order")
        saysNot("“My order” applies to everyone who can see this list")
    }

    @Test
    fun `a newer choice cancels a start that still waits`() {
        hangs = true
        show()
        openDialog()
        click("My order")
        cancelled shouldBe 0
        openDialog()
        click("By name") // marked, as nothing is written yet
        cancelled shouldBe 1
        orders.chosen shouldContainExactly listOf("l1" to ItemOrder.KIND)
    }

    @Test
    fun `an empty list has the choice too, and Cancel chooses nothing`() {
        items.seed(list(ItemOrder.KIND), emptyList())
        compose.setContent {
            TallyTheme(false) { OpenListRoute(model, "l1", sheet, {}, {}, { _, _ -> }, { _, _ -> }) }
        }
        openDialog()
        click("Cancel")
        compose.onNodeWithTag(SORT_ORDER_DIALOG_TAG).assertDoesNotExist()
        orders.chosen.shouldBeEmpty()
    }

    @Test
    fun `a tap on the marked My order of a shared list says nothing`() {
        orders.seed("l1", byHand)
        show(ItemOrder.HAND, sharedWith = "h1")
        openDialog()
        compose.onNodeWithText("My order", substring = true).performClick()
        saysNot("“My order” applies to everyone who can see this list")
    }

    @Test
    fun `a list read-only and back while the dialog is open shows no dialog`() {
        show()
        openDialog()
        for (schema in listOf(99L, 1L)) {
            items.seed(list(ItemOrder.KIND, schema = schema), rows)
            compose.waitForIdle()
        }
        compose.onNodeWithTag(SORT_ORDER_DIALOG_TAG).assertDoesNotExist()
    }

    @Test
    fun `the radio button is level with the first line of its label, also at 200 percent`() {
        RuntimeEnvironment.setFontScale(2f)
        show()
        openDialog()
        val mark = compose.onAllNodesWithTag(SORT_ORDER_MARK_TAG, true)[1].getBoundsInRoot()
        val label = compose.onNodeWithText("My order", useUnmergedTree = true).getBoundsInRoot()
        (mark.top + mark.bottom) shouldBe (label.top + label.bottom)
    }

    /** The title of the Danish dialog, opened at 200 percent font: one unbroken line, its style's size in sp. */
    private fun danishTitleSize(): Int {
        RuntimeEnvironment.setFontScale(2f)
        show()
        compose.onNodeWithContentDescription("Listemenu").performClick()
        click("Rækkefølge")
        val title = titleLayout()
        title.lineCount shouldBe 1
        return title.layoutInput.style.fontSize.value
            .toInt()
    }

    private fun titleLayout(): TextLayoutResult {
        val layouts = mutableListOf<TextLayoutResult>()
        compose
            .onNodeWithTag(SORT_ORDER_TITLE_TAG)
            .fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult]
            .action
            ?.invoke(layouts)
        return layouts.single()
    }

    // Android 14 and later grow a large title less than the body text, so it fits in the dialog's own style here
    @Test
    @Config(qualifiers = "da-w320dp-h640dp-xhdpi")
    fun `the Danish title is one whole word at 200 percent on a narrow phone`() {
        danishTitleSize() shouldBe HEADLINE_SP
    }

    @Test
    @Config(qualifiers = "da-w220dp-h640dp-xhdpi")
    fun `a title too wide for the dialog takes a smaller style and stays whole`() {
        danishTitleSize() shouldBe TITLE_MEDIUM_SP
    }

    @Test
    @Config(qualifiers = "da-w232dp-h640dp-xhdpi")
    fun `a title only a little too wide takes the next style, not the smallest`() {
        danishTitleSize() shouldBe TITLE_LARGE_SP
    }

    @Test
    @Config(qualifiers = "da-w160dp-h640dp-xhdpi")
    fun `a title too wide for every style stops at the smallest one`() {
        RuntimeEnvironment.setFontScale(2f)
        show()
        compose.onNodeWithContentDescription("Listemenu").performClick()
        click("Rækkefølge")
        val title = titleLayout()
        title.lineCount shouldBe 2
        title.layoutInput.style.fontSize.value
            .toInt() shouldBe TITLE_MEDIUM_SP
    }

    @Test
    @Config(qualifiers = "en-w180dp-h640dp-xhdpi")
    fun `a title that wraps between its words keeps the dialog's own style`() {
        RuntimeEnvironment.setFontScale(2f)
        show()
        openDialog()
        val title = titleLayout()
        title.lineCount shouldBe 2
        title.layoutInput.style.fontSize.value
            .toInt() shouldBe HEADLINE_SP
    }

    private companion object {
        const val HEADLINE_SP = 24
        const val TITLE_LARGE_SP = 22
        const val TITLE_MEDIUM_SP = 16
    }
}
