package dk.bjarkebjarke.tally.openlist

import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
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
import io.kotest.matchers.floats.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant

// trace: M2-270.10.2 ITEM-08.4 ITEM-08.10

private val MANY =
    (10..39).map {
        val at = Instant.ofEpochSecond(it.toLong())
        ListItem("Item $it", "Item $it", false, null, null, "sam", at, at, "sam")
    }

/** M2-270.10.2: the list scrolls while a row is held near its top or bottom edge. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-w360dp-h640dp")
class DragScrollTest {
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

    private fun show(rows: List<ListItem> = MANY) {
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
                rows.count { it.have },
                sort = ItemOrder.HAND,
            )
        items.seed(list, rows)
        orders.seed("l1", OpenOrder.ByHand(HandOrder(rows.map { it.id }, emptyMap())))
        compose.setContent {
            TallyTheme(false) {
                OpenListRoute(model, "l1", sheet, {}, {}, { _, _ -> }, { _, _ -> })
            }
        }
        compose.waitForIdle()
    }

    private val list get() = compose.onNodeWithTag(OPEN_LIST_ITEMS_TAG)

    /** How far the list is scrolled, in no unit but larger the further down. */
    private fun scrolled() = list.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()

    private fun handle(name: String) = compose.onNodeWithContentDescription("Move $name")

    private fun pixels(by: Dp) = with(compose.density) { by.toPx() }

    /** The distance from the middle of [name]'s handle to [to]. */
    private fun distance(
        name: String,
        to: Dp,
    ): Float = handle(name).getBoundsInRoot().let { pixels(to - (it.top + it.bottom) / 2) }

    private fun TouchInjectionScope.glide(by: Float) = repeat(STEPS) { moveBy(Offset(0f, by / STEPS)) }

    private fun hold(
        name: String,
        by: Float,
    ) {
        handle(name).performTouchInput {
            down(center)
            glide(by)
        }
        compose.waitForIdle()
    }

    private fun touch(
        name: String,
        block: TouchInjectionScope.() -> Unit,
    ) {
        handle(name).performTouchInput(block)
        compose.waitForIdle()
    }

    private fun movedOrder(rows: List<ListItem> = MANY) =
        HandOrder(
            rows.map { it.id },
            orders.moved
                .single()
                .second.places,
        ).sort(rows).map { it.name }

    @Test
    fun `a row held at the bottom edge scrolls to the end of the list and lands last`() {
        show()
        hold("Item 10", distance("Item 10", list.getBoundsInRoot().bottom))
        compose.onNodeWithText("Item 39").assertIsDisplayed()
        handle("Item 10").assertIsDisplayed()
        orders.moved.shouldBeEmpty()
        touch("Item 10") { up() }
        movedOrder() shouldContainExactly MANY.map { it.name }.drop(1) + "Item 10"
    }

    @Test
    fun `a row held at the top edge scrolls to the start of the list and lands first`() {
        show()
        list.performScrollToIndex(MANY.lastIndex)
        compose.waitForIdle()
        hold("Item 39", distance("Item 39", list.getBoundsInRoot().top))
        scrolled() shouldBe 0f
        handle("Item 39").assertIsDisplayed()
        touch("Item 39") { up() }
        movedOrder() shouldContainExactly listOf("Item 39") + MANY.map { it.name }.dropLast(1)
    }

    @Test
    fun `a row near an edge does not scroll the list while the finger has moved away from that edge`() {
        show()
        list.performScrollToIndex(5)
        compose.waitForIdle()
        val before = scrolled()
        hold("Item 15", pixels(30.dp))
        scrolled() shouldBe before
        touch("Item 15") { cancel() }
        val end = list.getBoundsInRoot().bottom
        val last =
            MANY.last {
                val found = compose.onAllNodes(hasContentDescription("Move ${it.name}"))
                found.fetchSemanticsNodes().isNotEmpty() && handle(it.name).getBoundsInRoot().bottom <= end
            }
        hold(last.name, -pixels(30.dp))
        scrolled() shouldBe before
    }

    @Test
    fun `a row taken down and back to where it was lifted does not scroll the list up`() {
        show()
        list.performScrollToIndex(5)
        compose.waitForIdle()
        val before = scrolled()
        val by = pixels(100.dp) / 3
        handle("Item 15").performTouchInput {
            down(center)
            glide(by)
            glide(-by)
        }
        compose.waitForIdle()
        scrolled() shouldBe before
    }

    @Test
    fun `the list scrolls frame by frame and stops when the finger leaves the edge`() {
        show()
        val by = distance("Item 11", list.getBoundsInRoot().bottom)
        compose.mainClock.autoAdvance = false
        handle("Item 11").performTouchInput {
            down(center)
            glide(by)
        }
        compose.mainClock.advanceTimeBy(WHILE_MS)
        val first = scrolled()
        first shouldBeGreaterThan 0f
        compose.mainClock.advanceTimeBy(WHILE_MS)
        scrolled() shouldBeGreaterThan first
        handle("Item 11").performTouchInput { glide(-by / 2) }
        compose.mainClock.advanceTimeBy(WHILE_MS)
        val stopped = scrolled()
        compose.mainClock.advanceTimeBy(WHILE_MS)
        scrolled() shouldBe stopped
    }

    @Test
    fun `a cancelled drag stops the scrolling`() {
        show()
        val by = distance("Item 11", list.getBoundsInRoot().bottom)
        compose.mainClock.autoAdvance = false
        handle("Item 11").performTouchInput {
            down(center)
            glide(by)
        }
        compose.mainClock.advanceTimeBy(WHILE_MS)
        handle("Item 11").performTouchInput { cancel() }
        compose.mainClock.advanceTimeBy(WHILE_MS)
        val stopped = scrolled()
        compose.mainClock.advanceTimeBy(WHILE_MS)
        scrolled() shouldBe stopped
        orders.moved.shouldBeEmpty()
    }

    @Test
    fun `with Missing on a row is scrolled down among the rows shown, and the hidden ones keep their order`() {
        val rows = MANY.map { if (it.name == "Item 39" || it.name == "Item 20") it.copy(have = true) else it }
        show(rows)
        compose.onNodeWithText("Missing").performClick()
        compose.waitForIdle()
        hold("Item 10", distance("Item 10", list.getBoundsInRoot().bottom))
        touch("Item 10") { up() }
        val order = movedOrder(rows)
        order.indexOf("Item 10") shouldBe order.indexOf("Item 38") + 1
        (order - "Item 10") shouldContainExactly rows.map { it.name } - "Item 10"
    }

    @Test
    fun `one gesture that rests at the edge scrolls to the end before it lets go`() {
        show()
        val by = distance("Item 10", list.getBoundsInRoot().bottom)
        touch("Item 10") {
            down(center)
            glide(by)
            repeat(RESTS) { moveBy(Offset.Zero, REST_MS) }
            up()
        }
        movedOrder() shouldContainExactly MANY.map { it.name }.drop(1) + "Item 10"
    }

    @Test
    @Config(qualifiers = "en-w360dp-h600dp")
    fun `a row held beside a row taller than the list stays under the finger`() {
        RuntimeEnvironment.setFontScale(2f)
        val tall = List(TALL_WORDS) { "Angel" }.joinToString(" ")
        show(MANY.mapIndexed { at, row -> if (at == 2) row.copy(name = tall) else row })
        hold("Item 10", distance("Item 10", list.getBoundsInRoot().bottom))
        handle("Item 10").assertIsDisplayed()
    }

    private companion object {
        const val RESTS = 100
        const val REST_MS = 100L
        const val TALL_WORDS = 80

        const val STEPS = 20
        const val WHILE_MS = 300L
    }
}
