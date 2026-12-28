package dk.bjarkebjarke.tally.openlist

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.SavedStateHandle
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.household.CurrentUser
import dk.bjarkebjarke.tally.domain.list.HandOrder
import dk.bjarkebjarke.tally.domain.list.ItemOrder
import dk.bjarkebjarke.tally.domain.list.ItemOrders
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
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
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

// trace: M2-270.8.2 ITEM-08.1 ITEM-08.2 ITEM-08.3 ITEM-08.8 ITEM-08.11

private fun item(
    name: String,
    at: Long,
    have: Boolean = false,
) = ListItem(name, name, have, null, null, "sam", Instant.ofEpochSecond(at), Instant.ofEpochSecond(at), "sam")

private val rows = listOf(item("Apple", 1), item("Bread", 2, have = true), item("Cheese", 3))

/** My order: Cheese, Apple, Bread. */
private val byHand = OpenOrder.ByHand(HandOrder(listOf("Cheese", "Apple", "Bread"), emptyMap()))

/** M2-270.8.2: the choice of a list's order, over the fakes. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en")
class SortOrderTest {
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
        sharedWith: String? = null,
        schema: Long = 1,
        shown: List<ListItem> = rows,
    ) {
        items.seed(list(sort, kind, sharedWith, schema), shown)
        compose.setContent {
            TallyTheme(false) { OpenListRoute(model, "l1", sheet, {}, {}, { _, _ -> }, { _, _ -> }) }
        }
        compose.waitForIdle()
    }

    private fun list(
        sort: ItemOrder,
        kind: ListKind = ListKind.PLAIN,
        sharedWith: String? = null,
        schema: Long = 1,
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

    private fun click(text: String) {
        compose.onNodeWithText(text).performClick()
        compose.waitForIdle()
    }

    private fun openMenu() {
        compose.onNodeWithContentDescription("List menu").performClick()
        compose.waitForIdle()
    }

    private fun openDialog() {
        openMenu()
        click("Sort order")
    }

    private fun says(text: String) = compose.onNodeWithText(text).assertIsDisplayed()

    private fun saysNot(text: String) = compose.onNodeWithText(text).assertDoesNotExist()

    @Test
    fun `the menu has Sort order with the current one under it`() {
        show(ItemOrder.KIND)
        openMenu()
        says("Sort order")
        says("By name")
    }

    @Test
    fun `the dialog marks the current order, and a collection sorts by release year`() {
        orders.seed("l1", byHand)
        show(ItemOrder.HAND, ListKind.COLLECTION)
        openDialog()
        compose.onNodeWithText("By release year").assertIsNotSelected()
        compose.onNodeWithText("My order", substring = true).assertIsSelected()
        saysNot("By name")
        says("Move items with the handle at the end of each row. New items go last.")
        saysNot("The sort order is the same for everyone who can see this list.")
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
    fun `choosing My order on a private list says nothing`() {
        show()
        openDialog()
        click("My order")
        orders.chosen shouldContainExactly listOf("l1" to ItemOrder.HAND)
        saysNot("“My order” applies to everyone who can see this list")
    }

    @Test
    fun `going back to by name says nothing`() {
        orders.seed("l1", byHand)
        show(ItemOrder.HAND, sharedWith = "h1")
        openDialog()
        click("By name")
        orders.chosen shouldContainExactly listOf("l1" to ItemOrder.KIND)
        saysNot("“My order” applies to everyone who can see this list")
    }

    @Test
    fun `Cancel chooses nothing`() {
        show()
        openDialog()
        click("Cancel")
        compose.onNodeWithTag(SORT_ORDER_DIALOG_TAG).assertDoesNotExist()
        orders.chosen.shouldBeEmpty()
    }

    @Test
    fun `a first choice the phone cannot make says that it needs a connection`() {
        orders.answer = OrderChoice.NeedsConnection
        show(sharedWith = "h1")
        openDialog()
        click("My order")
        says("This needs a connection: the whole list is not on this phone yet")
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
    fun `a choice that failed says nothing`() {
        orders.answer = OrderChoice.Failed
        show(sharedWith = "h1")
        openDialog()
        click("My order")
        orders.chosen shouldContainExactly listOf("l1" to ItemOrder.HAND)
        saysNot("This needs a connection: the whole list is not on this phone yet")
        saysNot("“My order” applies to everyone who can see this list")
    }

    @Test
    fun `an empty list has the choice too`() {
        show(shown = emptyList())
        openDialog()
        compose.onNodeWithTag(SORT_ORDER_DIALOG_TAG).assertExists()
    }

    @Test
    fun `a read-only list has no choice`() {
        show(ItemOrder.HAND, schema = 99)
        openMenu()
        saysNot("Sort order")
    }
}
