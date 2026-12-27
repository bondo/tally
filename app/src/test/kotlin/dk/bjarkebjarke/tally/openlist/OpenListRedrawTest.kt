package dk.bjarkebjarke.tally.openlist

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composer
import androidx.compose.runtime.CompositionTracer
import androidx.compose.runtime.InternalComposeTracingApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.SavedStateHandle
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.household.CurrentUser
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.TallyList
import dk.bjarkebjarke.tally.itemsheet.ItemSheetViewModel
import dk.bjarkebjarke.tally.testing.FakeCurrentMembership
import dk.bjarkebjarke.tally.testing.FakeHouseholdDetails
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

// trace: M2-344 ITEM-04.1 ITEM-05.1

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
    private val model = OpenListViewModel(items, FakeLastOpenedStore(), me, FakeHouseholdDetails()) { 9_000L }
    private val sheet = ItemSheetViewModel(items, { 9_000L }, SavedStateHandle())

    /** How many times a row was composed, counted through the trace marks the Compose compiler writes. */
    private var drawn = 0
    private var counting = false

    @Before
    fun count() {
        Composer.setTracer(
            object : CompositionTracer {
                override fun isTraceInProgress() = counting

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
        counting = true
    }

    @After
    fun stopCounting() {
        counting = false
    }

    private fun show() {
        items.seed(LIST, ITEMS)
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
    fun theCountSeesEveryRowOfTheFirstDraw() {
        show()
        drawn shouldBe ROWS
    }

    @Test
    fun aReportOfTheListAloneDrawsNoRow() {
        show()
        drawnBy { items.seed(LIST.copy(haveCount = 1), ITEMS) } shouldBe 0
        compose.onNodeWithText("0 of $ROWS").assertIsDisplayed() // the report did arrive: the progress is the items'
    }

    @Test
    fun aTickDrawsOnlyItsRow() {
        show()
        val ticked = ITEMS.map { if (it.id == "2") it.copy(have = true) else it }
        drawnBy { items.seed(LIST, ticked) } shouldBe 1
    }

    @Test
    fun theLastingEditActionOpensTheItemAsItIsNow() {
        show()
        items.seed(LIST, ITEMS.map { if (it.id == "3") it.copy(name = "Rye bread") else it })
        compose.onNodeWithText("Rye bread").performClick()
        compose.waitForIdle()
        (sheet.uiState.value.target as dk.bjarkebjarke.tally.itemsheet.ItemSheetTarget.Edit).opened.name shouldBe
            "Rye bread"
    }
}
