package dk.bjarkebjarke.tally.openlist

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTestConfig
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.lifecycle.SavedStateHandle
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
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.comparables.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.time.Instant
import java.util.concurrent.TimeUnit

// trace: M2-270.10.1 ITEM-08.4

private fun item(
    name: String,
    at: Long,
) = ListItem(name, name, false, null, null, "sam", Instant.ofEpochSecond(at), Instant.ofEpochSecond(at), "sam")

private val ITEMS = listOf("Apple", "Bread", "Cheese", "Dates").mapIndexed { at, name -> item(name, at + 1L) }

/** M2-270.10.1: dragging a row of the open list by its handle. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en")
class DragRowsTest {
    /** The system's animator duration scale: 0 with animations turned off. */
    private var animations = 1f

    @get:Rule
    val compose =
        createAndroidComposeRule<ComponentActivity>(
            ComposeUiTestConfig(
                object : MotionDurationScale {
                    override val scaleFactor get() = animations
                },
            ),
        )

    /** Whether the route is in the composition. */
    private var composed by mutableStateOf(true)

    private val items = FakeItems("sam")
    private val orders = FakeItemOrders()
    private val me = FakeCurrentMembership().apply { user = CurrentUser("sam", "h1") }
    private val model =
        OpenListViewModel(items, FakeLastOpenedStore(), me, FakeHouseholdDetails(), OpenListWork(orders = orders)) {
            9_000L
        }
    private val sheet = ItemSheetViewModel(items, { 9_000L }, SavedStateHandle())

    private fun seed(rows: List<ListItem>) {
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
                sort = ItemOrder.HAND,
            )
        items.seed(list, rows)
    }

    private fun show(rows: List<ListItem> = ITEMS) {
        seed(rows)
        orders.seed("l1", OpenOrder.ByHand(HandOrder(rows.map { it.id }, emptyMap())))
        compose.setContent {
            TallyTheme(false) {
                if (composed) {
                    OpenListRoute(
                        model,
                        "l1",
                        sheet,
                        {},
                        {},
                        { _, _ -> },
                        { _, _ -> },
                        changingConfigurations = { true },
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    private fun handle(name: String) = compose.onNodeWithContentDescription("Move $name")

    private fun top(name: String) = compose.onNodeWithText(name).getBoundsInRoot().top

    private val rowHeight get() = top("Bread") - top("Apple")

    /** Puts a finger on [name]'s handle and moves it [rows] row heights down; it stays there. */
    private fun drag(
        name: String,
        rows: Float,
    ) {
        val by = with(compose.density) { (rowHeight * rows).toPx() }
        handle(name).performTouchInput {
            down(center)
            repeat(STEPS) { moveBy(Offset(0f, by / STEPS)) }
        }
        compose.waitForIdle()
    }

    private fun lift(name: String) {
        handle(name).performTouchInput { up() }
        compose.waitForIdle()
    }

    private fun namesDown() = ITEMS.map { it.name }.sortedBy { top(it).value }

    private fun addItem() = compose.onNode(hasText("Add item"))

    @Test
    fun `the row follows the finger, the others make room, and the drop writes one move`() {
        show()
        val before = top("Apple")
        val height = rowHeight
        addItem().assertExists()
        drag("Apple", 2.2f)
        (top("Apple") - before) shouldBeGreaterThan height * 1.5f
        namesDown() shouldContainExactly listOf("Bread", "Cheese", "Apple", "Dates")
        addItem().assertDoesNotExist()
        orders.moved.shouldBeEmpty()
        lift("Apple")
        addItem().assertExists()
        HandOrder(
            ITEMS.map { it.id },
            orders.moved
                .single()
                .second.places,
        ).sort(ITEMS)
            .map { it.name } shouldContainExactly listOf("Bread", "Cheese", "Apple", "Dates")
    }

    @Test
    fun `a row dragged up and a row dragged back to its place`() {
        show()
        drag("Dates", -2.2f)
        namesDown() shouldContainExactly listOf("Apple", "Dates", "Bread", "Cheese")
        val back = with(compose.density) { (rowHeight * 2.2f).toPx() }
        handle("Dates").performTouchInput { moveBy(Offset(0f, back)) }
        compose.waitForIdle()
        lift("Dates")
        namesDown() shouldContainExactly ITEMS.map { it.name }
        orders.moved.shouldBeEmpty()
    }

    @Test
    fun `a tap on the handle still opens its menu`() {
        show()
        handle("Bread").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Move to top").assertExists()
        addItem().assertExists()
    }

    @Test
    fun `a held row that someone else removes ends the drag with the message`() {
        show()
        drag("Apple", 1.2f)
        compose.runOnIdle { seed(ITEMS.drop(1)) }
        compose.waitForIdle()
        compose.onNodeWithText("Apple").assertDoesNotExist()
        compose.onNodeWithText("This item was removed").assertExists()
        addItem().assertExists()
        orders.moved.size shouldBe 0
    }

    @Test
    fun `a drag can start at the very edge of the row, beside the handle's icon`() {
        show()
        val by = with(compose.density) { (rowHeight * 1.2f).toPx() }
        handle("Apple").performTouchInput {
            down(Offset(width - 1f, 1f))
            repeat(STEPS) { moveBy(Offset(0f, by / STEPS)) }
        }
        compose.waitForIdle()
        lift("Apple")
        namesDown() shouldContainExactly listOf("Bread", "Apple", "Cheese", "Dates")
        orders.moved.size shouldBe 1
    }

    @Test
    fun `a row is dragged and dropped with animations turned off`() {
        animations = 0f
        show()
        drag("Apple", 2.2f)
        namesDown() shouldContainExactly listOf("Bread", "Cheese", "Apple", "Dates")
        lift("Apple")
        namesDown() shouldContainExactly listOf("Bread", "Cheese", "Apple", "Dates")
        orders.moved.size shouldBe 1
    }

    @Test
    fun `a gesture the system takes away puts the row back and writes nothing`() {
        show()
        drag("Apple", 2.2f)
        handle("Apple").performTouchInput { cancel() }
        compose.waitForIdle()
        namesDown() shouldContainExactly ITEMS.map { it.name }
        addItem().assertExists()
        orders.moved.shouldBeEmpty()
    }

    @Test
    fun `a screen that leaves with a row held gives the drag up`() {
        show()
        drag("Apple", 2.2f)
        compose.runOnIdle { composed = false }
        compose.waitForIdle()
        compose.runOnIdle { composed = true }
        compose.waitForIdle()
        namesDown() shouldContainExactly ITEMS.map { it.name }
        addItem().assertExists()
        orders.moved.shouldBeEmpty()
    }

    /** Sixteen rows of which the fifth is much taller, with the font at 200 %. */
    private fun showWithATallRow() {
        RuntimeEnvironment.setFontScale(2f)
        show((1..16).map { item(if (it == 5) TALL else "Row $it", it.toLong()) })
    }

    private val listBounds get() = compose.onNodeWithTag(OPEN_LIST_ITEMS_TAG).getBoundsInRoot()

    /** Drags [name] until its handle's middle is at [edge], back to where it was, and lets go. */
    private fun dragToAndBack(
        name: String,
        edge: Dp,
    ) {
        val bounds = handle(name).getBoundsInRoot()
        val by = with(compose.density) { (edge - (bounds.top + bounds.bottom) / 2).toPx() }
        handle(name).performTouchInput {
            down(center)
            repeat(STEPS) { moveBy(Offset(0f, by / STEPS)) }
        }
        compose.waitForIdle()
        handle(name).assertIsDisplayed()
        handle(name).performTouchInput { repeat(STEPS) { moveBy(Offset(0f, -by / STEPS)) } }
        compose.waitForIdle()
        lift(name)
    }

    @Test
    @Config(qualifiers = "en-w360dp-h600dp")
    fun `a row dragged past a tall row cut by the bottom edge stays in view and comes back`() {
        showWithATallRow()
        dragToAndBack("Row 1", listBounds.bottom - 1.dp)
        orders.moved.shouldBeEmpty()
    }

    @Test
    @Config(qualifiers = "en-w360dp-h600dp")
    fun `a row dragged past a tall row cut by the top edge stays in view and comes back`() {
        showWithATallRow()
        compose.onNodeWithTag(OPEN_LIST_ITEMS_TAG).performScrollToIndex(4)
        // Most of the tall row is above the list's top edge
        val cut = with(compose.density) { (compose.onNodeWithText(TALL).getBoundsInRoot().height * 0.4f).toPx() }
        compose.onNodeWithTag(OPEN_LIST_ITEMS_TAG).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, cut) }
        compose.waitForIdle()
        dragToAndBack("Row 7", listBounds.top + 1.dp)
        orders.moved.shouldBeEmpty()
    }

    @Test
    @Config(qualifiers = "en-w360dp-h640dp")
    fun `a resting finger does not scroll the list, which scrolls again after the drag`() {
        show((1..20).map { item("Row $it", it.toLong()) })
        val by = with(compose.density) { (top("Row 3") - top("Row 6")).toPx() }
        handle("Row 6").performTouchInput {
            down(center)
            repeat(STEPS) { moveBy(Offset(0f, by / STEPS)) }
        }
        compose.waitForIdle()
        handle("Row 6").performTouchInput { repeat(2) { moveBy(Offset.Zero) } }
        compose.waitForIdle()
        lift("Row 6")
        (top("Row 2") < top("Row 6") && top("Row 6") < top("Row 3")) shouldBe true
        orders.moved.size shouldBe 1
        ShadowLooper.idleMainLooper(5, TimeUnit.SECONDS) // the dropped row stops waiting for its new order
        for (cancelled in listOf(false, true)) {
            if (cancelled) handle("Row 8").performTouchInput { down(center) }
            if (cancelled) handle("Row 8").performTouchInput { moveBy(Offset(0f, height * 2f)) }
            if (cancelled) addItem().assertDoesNotExist()
            if (cancelled) handle("Row 8").performTouchInput { cancel() }
            val before = top("Row 8")
            compose.onNodeWithTag(OPEN_LIST_ITEMS_TAG).performTouchInput { swipeUp(bottom * 0.6f, bottom * 0.4f) }
            compose.waitForIdle()
            (top("Row 8") < before) shouldBe true
        }
    }

    private companion object {
        const val TALL = "Angel with trumpet and two small stars, gold-plated, a gift from grandmother in 1986"
        const val STEPS = 20
    }
}
