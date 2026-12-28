package dk.bjarkebjarke.tally.openlist

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composer
import androidx.compose.runtime.CompositionTracer
import androidx.compose.runtime.InternalComposeTracingApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.SavedStateHandle
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.household.CurrentUser
import dk.bjarkebjarke.tally.domain.list.HandOrder
import dk.bjarkebjarke.tally.domain.list.ItemOrder
import dk.bjarkebjarke.tally.domain.list.ItemSorter
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.OpenOrder
import dk.bjarkebjarke.tally.domain.list.TallyList
import dk.bjarkebjarke.tally.itemsheet.ItemSheetTarget
import dk.bjarkebjarke.tally.itemsheet.ItemSheetViewModel
import dk.bjarkebjarke.tally.testing.FakeCurrentMembership
import dk.bjarkebjarke.tally.testing.FakeHouseholdDetails
import dk.bjarkebjarke.tally.testing.FakeItemOrders
import dk.bjarkebjarke.tally.testing.FakeItems
import dk.bjarkebjarke.tally.testing.FakeLastOpenedStore
import io.kotest.matchers.shouldBe
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

// trace: M2-344 M2-270.9.1

private const val ROWS = 6

private val LIST = TallyList("l1", ListKind.PLAIN, "Indkøb", "sam", null, Instant.EPOCH, Instant.EPOCH, ROWS, 0)

private val ITEMS =
    (1..ROWS).map {
        ListItem("$it", "Item $it", false, null, null, "sam", Instant.ofEpochSecond(1), Instant.EPOCH, "sam")
    }

/** M2-344 (R-03): a report that leaves a row's item as it was does not draw the row again. */
@OptIn(InternalComposeTracingApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en")
class OpenListRedrawTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val items = FakeItems("sam")
    private val me = FakeCurrentMembership().apply { user = CurrentUser("sam", "h1") }
    private val orders = FakeItemOrders()
    private val work = OpenListWork(orders = orders)
    private val model = OpenListViewModel(items, FakeLastOpenedStore(), me, FakeHouseholdDetails(), work) { 9_000L }
    private val sheet = ItemSheetViewModel(items, { 9_000L }, SavedStateHandle())

    /** How many times a row was composed, counted through the trace marks the Compose compiler writes. */
    private var drawn = 0

    private var sorts = 0
    private var keys = 0

    @Before
    fun count() {
        work.sorter = { ItemSorter(onSort = { sorts++ }, onKey = { keys++ }) }
        Composer.setTracer(
            object : CompositionTracer {
                override fun isTraceInProgress() = true

                override fun traceEventStart(
                    key: Int,
                    dirty1: Int,
                    dirty2: Int,
                    info: String,
                ) {
                    if (info.startsWith("dk.bjarkebjarke.tally.openlist.ItemRow ")) drawn++
                }

                override fun traceEventEnd() = Unit
            },
        )
    }

    @After
    fun stopCounting() = Composer.setTracer(null)

    private fun show(list: TallyList = LIST) {
        items.seed(list, ITEMS)
        compose.setContent {
            TallyTheme(false) {
                OpenListRoute(model, "l1", sheet, onBack = {}, onRename = {}, onDelete = {
                    _,
                    _,
                    ->
                }, onShare = { _, _ -> })
            }
        }
        compose.waitForIdle()
    }

    /** The rows composed because of [report]. */
    private fun drawnBy(report: () -> Unit): Int {
        compose.waitForIdle()
        drawn = 0
        report()
        compose.waitForIdle()
        return drawn
    }

    @Test
    fun aReportOfTheListAloneDrawsNoRow() {
        show()
        drawnBy { items.seed(LIST.copy(name = "Mad"), ITEMS) } shouldBe 0
        compose.onNodeWithText("Mad").assertIsDisplayed() // the report did arrive
    }

    @Test
    fun aTickDrawsOnlyItsRow() {
        show()
        drawn shouldBe ROWS // the count does see the rows
        val ticked = ITEMS.map { if (it.id == "2") it.copy(have = true) else it }
        drawnBy { items.seed(LIST, ticked) } shouldBe 1
    }

    @Test
    fun aReportOfTheListAloneSortsNothingAndATickMakesNoKey() {
        show()
        (sorts to keys) shouldBe (1 to ROWS)
        drawnBy { items.seed(LIST.copy(name = "Mad"), ITEMS) }
        (sorts to keys) shouldBe (1 to ROWS)
        drawnBy { items.seed(LIST, ITEMS.map { if (it.id == "2") it.copy(have = true) else it }) }
        (sorts to keys) shouldBe (2 to ROWS)
    }

    @Test
    fun inMyOrderAReportThatLeavesTheRowsAsTheyWereDrawsNoRow() {
        val mine = LIST.copy(sort = ItemOrder.HAND, schemaVersion = 1)
        orders.seed("l1", OpenOrder.ByHand(HandOrder(ITEMS.map { it.id }, emptyMap())))
        show(mine)
        compose.onNodeWithContentDescription("Move Item 2").assertIsDisplayed() // the rows can move
        drawnBy { items.seed(mine.copy(name = "Mad"), ITEMS) } shouldBe 0
        compose.onNodeWithText("Mad").assertIsDisplayed()
        // The same order read anew: a new HandRows, which has no value equality
        drawnBy { orders.seed("l1", OpenOrder.ByHand(HandOrder(ITEMS.map { it.id }, emptyMap()))) } shouldBe 0
        drawnBy { items.seed(mine, ITEMS.map { if (it.id == "2") it.copy(have = true) else it }) } shouldBe 1
    }

    @Test
    fun theLastingEditActionOpensTheItemAsItIsNow() {
        show()
        items.seed(LIST, ITEMS.map { if (it.id == "3") it.copy(name = "Rye bread") else it })
        compose.onNodeWithText("Rye bread").performClick()
        compose.waitForIdle()
        (sheet.uiState.value.target as ItemSheetTarget.Edit).opened.name shouldBe
            "Rye bread"
    }
}
