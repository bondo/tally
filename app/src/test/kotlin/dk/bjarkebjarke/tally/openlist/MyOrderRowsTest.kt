package dk.bjarkebjarke.tally.openlist

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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
import dk.bjarkebjarke.tally.domain.list.TallyList
import dk.bjarkebjarke.tally.itemsheet.ItemSheetViewModel
import dk.bjarkebjarke.tally.testing.FakeCurrentMembership
import dk.bjarkebjarke.tally.testing.FakeHouseholdDetails
import dk.bjarkebjarke.tally.testing.FakeItemOrders
import dk.bjarkebjarke.tally.testing.FakeItems
import dk.bjarkebjarke.tally.testing.FakeLastOpenedStore
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

// trace: M2-270.8.1 ITEM-08.1 ITEM-08.6 ITEM-08.11

private fun item(
    name: String,
    at: Long,
    have: Boolean = false,
) = ListItem(name, name, have, null, null, "sam", Instant.ofEpochSecond(at), Instant.ofEpochSecond(at), "sam")

private val rows = listOf(item("Apple", 1), item("Bread", 2, have = true), item("Cheese", 3))

/** My order: Cheese, Apple, Bread. */
private val byHand = OpenOrder.ByHand(HandOrder(listOf("Cheese", "Apple", "Bread"), emptyMap()))

/** M2-270.8.1: the open list shown in My order, over the fakes. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en")
class MyOrderRowsTest {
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
        sort: ItemOrder = ItemOrder.KIND,
        kind: ListKind = ListKind.PLAIN,
        schema: Long = 1,
        unconfirmed: Set<String> = emptySet(),
    ) {
        items.seed(list(sort, kind, schema), rows, unconfirmed)
        compose.setContent {
            TallyTheme(false) { OpenListRoute(model, "l1", sheet, {}, {}, { _, _ -> }, { _, _ -> }) }
        }
        compose.waitForIdle()
    }

    private fun list(
        sort: ItemOrder,
        kind: ListKind = ListKind.PLAIN,
        schema: Long = 1,
    ) = TallyList(
        "l1",
        kind,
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
    fun `a read-only list is shown in My order`() {
        orders.seed("l1", byHand)
        show(ItemOrder.HAND, schema = 99)
        shownNames() shouldContainExactly listOf("Cheese", "Apple", "Bread")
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
}
