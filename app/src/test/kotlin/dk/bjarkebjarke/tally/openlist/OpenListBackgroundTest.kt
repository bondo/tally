package dk.bjarkebjarke.tally.openlist

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.SavedStateHandle
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.household.CurrentUser
import dk.bjarkebjarke.tally.domain.list.HandOrder
import dk.bjarkebjarke.tally.domain.list.ItemOrder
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
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration
import java.time.Instant

// trace: M2-116

private fun list(
    id: String,
    name: String,
) = TallyList(id, ListKind.PLAIN, name, "sam", null, Instant.EPOCH, Instant.EPOCH, 0, 0)

private fun item(n: Int) = "Item ${n.toString().padStart(3, '0')}"

private val many =
    (0 until COUNT).map { ListItem("i$it", item(it), false, null, null, "sam", Instant.EPOCH, Instant.EPOCH, "sam") }

/** [items] whose lists are read only while [answers]: a read the phone takes its time over. */
private class SlowItems(
    private val items: Items,
) : Items by items {
    val answers = MutableStateFlow(true)

    override fun open(listId: String): Flow<OpenList> =
        flow {
            answers.first { it }
            emitAll(items.open(listId))
        }
}

/**
 * M2-116 (review U-01): after more than 5 s in the background the list stops listening and is read again on return. The
 * rows read before stay drawn meanwhile, so the list keeps its place.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en")
class OpenListBackgroundTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val stored = FakeItems("sam").apply { seed(list("l1", "Shopping"), many) }
    private val items = SlowItems(stored)
    private val me = FakeCurrentMembership().apply { user = CurrentUser("sam", "h1") }
    private val orders = FakeItemOrders()
    private val work = OpenListWork(background = offTheCallersThread().background, orders = orders)
    private val model = OpenListViewModel(items, FakeLastOpenedStore(), me, FakeHouseholdDetails(), work) { 1L }
    private val sheet = ItemSheetViewModel(items, { 1L }, SavedStateHandle())
    private var backs = 0

    private fun openAndScroll(there: String = item(SCROLLED_TO)) {
        compose.setContent {
            TallyTheme(false) {
                OpenListRoute(model, "l1", sheet, onBack = { backs++ }, onRename = {}, onDelete = {
                    _,
                    _,
                    ->
                }, onShare = {
                    _,
                    _,
                    ->
                })
            }
        }
        compose.onNodeWithTag(OPEN_LIST_ITEMS_TAG).performScrollToIndex(SCROLLED_TO)
        compose.onNodeWithText(there).assertIsDisplayed()
    }

    /** Six seconds in the background, past the 5 s the listener is kept, then back with the read not yet answered. */
    private fun awayAndBack(meanwhile: () -> Unit = {}) {
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        compose.waitForIdle() // the screen stops collecting, which starts the 5 s
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(6))
        items.answers.value = false
        meanwhile()
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitForIdle()
    }

    private fun answer() {
        items.answers.value = true
        compose.waitForIdle()
    }

    @Test
    fun theListKeepsItsPlaceWhileItIsReadAgain() {
        openAndScroll()
        awayAndBack()
        compose.onNodeWithText(item(SCROLLED_TO)).assertIsDisplayed()
        answer()
        compose.onNodeWithText(item(SCROLLED_TO)).assertIsDisplayed()
    }

    // trace: M2-270.8.1
    @Test
    fun aListInMyOrderKeepsItsPlaceWhileItsOrderIsReadAgain() {
        val handOrder = many.asReversed() // not the order by name, so a jump to today's order shows
        val byHand = OpenOrder.ByHand(HandOrder(handOrder.map { it.id }, emptyMap()))
        stored.seed(list("l1", "Shopping").copy(sort = ItemOrder.HAND), many)
        orders.seed("l1", byHand)
        val there = handOrder[SCROLLED_TO].name
        openAndScroll(there)
        awayAndBack { orders.seed("l1", OpenOrder.Loading) }
        answer()
        (model.uiState.value as OpenListUiState.Loaded).rows.map { it.name } shouldBe handOrder.map { it.name }
        compose.onNodeWithText(there).assertIsDisplayed()
        orders.seed("l1", byHand)
        compose.waitForIdle()
        compose.onNodeWithText(there).assertIsDisplayed()
    }

    @Test
    fun whatChangedMeanwhileShowsOnceItIsRead() {
        openAndScroll()
        awayAndBack { stored.seed(list("l1", "Groceries"), many) }
        answer()
        compose.onNodeWithText("Groceries").assertIsDisplayed()
        compose.onNodeWithText(item(SCROLLED_TO)).assertIsDisplayed()
    }

    @Test
    fun aListDeletedMeanwhileIsStillLeft() {
        openAndScroll()
        awayAndBack { stored.seed(list("l1", "Shopping").copy(deleting = true)) }
        answer()
        backs shouldBe 1
    }

    @Test
    fun anotherListDoesNotShowTheRowsOfTheOneBefore() {
        stored.seed(list("l2", "Films"))
        openAndScroll()
        items.answers.value = false
        compose.runOnUiThread { model.open("l2") }
        compose.waitForIdle()
        compose.onNodeWithText(item(SCROLLED_TO)).assertDoesNotExist()
    }

    @Test
    fun theSameListOpenedAgainStartsFromNothing() {
        openAndScroll()
        items.answers.value = false
        compose.runOnUiThread { model.open("l1") }
        compose.waitForIdle()
        compose.onNodeWithText(item(SCROLLED_TO)).assertDoesNotExist()
    }
}

private const val COUNT = 200
private const val SCROLLED_TO = 150
