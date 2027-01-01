package dk.bjarkebjarke.tally.openlist

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTestConfig
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.lifecycle.SavedStateHandle
import dk.bjarkebjarke.tally.Sizes
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.connectivity.OFFLINE_BANNER_TAG
import dk.bjarkebjarke.tally.domain.connectivity.BannerState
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
import io.kotest.matchers.comparables.shouldBeLessThan
import io.kotest.matchers.floats.shouldBeLessThan
import io.kotest.matchers.ints.shouldBeGreaterThan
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
// trace: M2-270.10.1.1 ITEM-08.4
// trace: M2-270.10.2 ITEM-08.4

private fun item(
    name: String,
    at: Long,
) = ListItem(name, name, false, null, null, "sam", Instant.ofEpochSecond(at), Instant.ofEpochSecond(at), "sam")

private val ITEMS = listOf("Apple", "Bread", "Cheese", "Dates").mapIndexed { at, name -> item(name, at + 1L) }

// trace: M2-412.5 SYNC-01.4 SYNC-01.9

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

    private var banner by mutableStateOf(BannerState.None)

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

    private var primary = 0

    private var slop = 0f

    private fun show(rows: List<ListItem> = ITEMS) {
        seed(rows)
        orders.seed("l1", OpenOrder.ByHand(HandOrder(rows.map { it.id }, emptyMap())))
        compose.setContent {
            TallyTheme(false) {
                primary = MaterialTheme.colorScheme.primary.toArgb()
                slop = LocalViewConfiguration.current.touchSlop
                if (composed) {
                    OpenListRoute(
                        model,
                        "l1",
                        sheet,
                        {},
                        {},
                        { _, _ -> },
                        { _, _ -> },
                        banner,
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
        val height = rowHeight // before the rows change places
        drag("Dates", -2.2f)
        namesDown() shouldContainExactly listOf("Apple", "Dates", "Bread", "Cheese")
        val back = with(compose.density) { (height * 2.2f).toPx() }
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
        val by = with(compose.density) { ((top("Cheese") - top("Bread")) * 1.2f).toPx() }
        handle("Bread").performTouchInput {
            down(1, center)
            repeat(STEPS) { moveBy(1, Offset(0f, by / STEPS)) }
            up(1)
        }
        compose.waitForIdle()
        orders.moved.size shouldBe 1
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

    private fun inPrimary(name: String) =
        handle(name).captureToImage().let { image ->
            IntArray(image.width * image.height).also { image.readPixels(it) }.count { it == primary }
        }

    @Test
    fun `the handle of the held row is in the primary colour until the drop`() {
        show()
        inPrimary("Apple") shouldBe 0
        drag("Apple", 2.2f)
        inPrimary("Apple") shouldBeGreaterThan 0
        inPrimary("Bread") shouldBe 0
        lift("Apple")
        inPrimary("Apple") shouldBe 0
    }

    private val many = (10..39).map { item("Item $it", it.toLong()) }

    private val manyHeight get() = top("Item 17") - top("Item 16")

    private fun scrollTo(index: Int) {
        compose.onNodeWithTag(OPEN_LIST_ITEMS_TAG).performScrollToIndex(index)
        compose.waitForIdle()
    }

    private fun dragBy(
        name: String,
        by: Dp,
    ) {
        val pixels = with(compose.density) { by.toPx() }
        handle(name).performTouchInput {
            down(center)
            repeat(STEPS) { moveBy(Offset(0f, pixels / STEPS)) }
        }
        compose.waitForIdle()
    }

    @Test
    fun `a row dropped near the bottom of a long list stays where it was dropped`() {
        show(many)
        val end = compose.onNodeWithTag(OPEN_LIST_ITEMS_TAG).getBoundsInRoot().bottom
        dragBy("Item 11", end - top("Item 11") - 80.dp)
        val dropped = top("Item 11")
        lift("Item 11")
        compose.mainClock.advanceTimeBy(5_000)
        compose.waitForIdle()
        orders.moved.size shouldBe 1
        // Scrolled no further than to clear the room kept for Add item
        (dropped - top("Item 11")).value shouldBeLessThan (Sizes.fab * 2).value
        compose.onNodeWithText("Item 12").assertIsDisplayed()
    }

    @Test
    fun `dragging the first row in view of a scrolled list leaves the list where it is`() {
        show(many)
        scrollTo(5)
        val height = manyHeight
        val after = top("Item 18")
        dragBy("Item 15", height * 2.2f)
        top("Item 18") shouldBe after
        top("Item 16") shouldBe after - height * 3
    }

    @Test
    fun `a cancelled drag in a scrolled list leaves the list where it was`() {
        show(many)
        scrollTo(5)
        val first = top("Item 15")
        dragBy("Item 15", manyHeight * 2.2f)
        handle("Item 15").performTouchInput { cancel() }
        compose.waitForIdle()
        top("Item 15") shouldBe first
    }

    @Test
    fun `a second finger on another handle does not take the held row over`() {
        show()
        val height = rowHeight
        val apple = handle("Apple").getBoundsInRoot()
        val dates = handle("Dates").getBoundsInRoot()
        val (first, second, step) =
            with(compose.density) {
                Triple(
                    Offset(apple.left.toPx() + 5f, apple.top.toPx() + 5f),
                    Offset(dates.left.toPx() + 5f, dates.top.toPx() + 5f),
                    (height * 1.2f).toPx(),
                )
            }
        compose.onRoot().performTouchInput {
            down(0, first)
            repeat(STEPS) { moveBy(0, Offset(0f, step / STEPS)) }
        }
        compose.waitForIdle()
        val held = top("Apple")
        compose.onRoot().performTouchInput {
            down(1, second)
            repeat(STEPS) { moveBy(1, Offset(0f, -step / STEPS)) }
        }
        compose.waitForIdle()
        top("Apple") shouldBe held
        compose.onRoot().performTouchInput { up(1) }
        compose.waitForIdle()
        orders.moved.shouldBeEmpty()
        addItem().assertDoesNotExist()
        compose.onRoot().performTouchInput { up(0) }
        compose.waitForIdle()
        orders.moved.size shouldBe 1
        namesDown() shouldContainExactly listOf("Bread", "Apple", "Cheese", "Dates")
    }

    @Test
    fun `a flick that lets go before a frame still lands where the finger was`() {
        show()
        val by = with(compose.density) { (rowHeight * 2.2f).toPx() }
        handle("Apple").performTouchInput {
            down(center)
            repeat(STEPS) { moveBy(Offset(0f, by / STEPS)) }
            up()
        }
        compose.waitForIdle()
        namesDown() shouldContainExactly listOf("Bread", "Cheese", "Apple", "Dates")
        orders.moved.size shouldBe 1
    }

    @Test
    fun `a flick in a scrolled list leaves the list where it is`() {
        show(many)
        scrollTo(5)
        val after = top("Item 18")
        val by = with(compose.density) { (manyHeight * 2.2f).toPx() }
        handle("Item 15").performTouchInput {
            down(center)
            repeat(STEPS) { moveBy(Offset(0f, by / STEPS), delayMillis = 0) }
            up()
        }
        compose.waitForIdle()
        orders.moved.size shouldBe 1
        top("Item 18") shouldBe after
    }

    /** Flicks [name]'s handle down by [by] pixels before a frame, then [then] ends the gesture or takes it back. */
    private fun flick(
        name: String,
        by: Float,
        then: TouchInjectionScope.() -> Unit,
    ) {
        handle(name).performTouchInput {
            down(center)
            repeat(STEPS) { moveBy(Offset(0f, by / STEPS), delayMillis = 0) }
            then()
        }
        compose.waitForIdle()
    }

    /** Another member moves the last of [many] to the top. */
    private fun moveTheLastToTheTop() {
        val ids = many.map { it.id }
        compose.runOnIdle {
            orders.seed("l1", OpenOrder.ByHand(HandOrder(ids.takeLast(1) + ids.dropLast(1), emptyMap())))
        }
        compose.waitForIdle()
    }

    private fun TouchInjectionScope.backAndUp(by: Float) {
        repeat(STEPS) { moveBy(Offset(0f, -by / STEPS), delayMillis = 0) }
        up()
    }

    @Test
    fun `a flick there and back moves nothing and leaves the list for the next change`() {
        show(many)
        scrollTo(5)
        val after = top("Item 18")
        val by = with(compose.density) { (manyHeight * 2.2f).toPx() }
        flick("Item 15", by) { backAndUp(by) }
        orders.moved.shouldBeEmpty()
        (top("Item 15") < top("Item 16")) shouldBe true
        moveTheLastToTheTop()
        top("Item 18") shouldBe after
    }

    @Test
    fun `a flick the system takes away leaves the list for the next change`() {
        show(many)
        scrollTo(5)
        val after = top("Item 18")
        val by = with(compose.density) { (manyHeight * 2.2f).toPx() }
        flick("Item 15", by) { cancel(delayMillis = 0) }
        orders.moved.shouldBeEmpty()
        moveTheLastToTheTop()
        top("Item 18") shouldBe after
    }

    /** A position over a list of the four rows, laid out. */
    private fun positionOverRows(): DragPosition {
        val list = LazyListState()
        val position = DragPosition(list)
        compose.setContent {
            LazyColumn(Modifier.size(200.dp), state = list) {
                items(ITEMS, key = { it.id }) { Box(Modifier.size(40.dp)) }
            }
        }
        compose.waitForIdle()
        compose.runOnIdle { position.composed(ITEMS, null) }
        return position
    }

    @Test
    fun `a finger whose lift was refused asks for no moves and holds no row`() {
        val position = positionOverRows()
        val asked = mutableListOf<Int>()
        val lifts = mutableListOf<String>()
        var free = false
        val drag = DragCallbacks(lift = { lifts.add(it) && free }, to = { asked.add(it) })
        compose.runOnIdle {
            val refused = position.finger("Apple", drag) {}
            refused.start()
            refused.by(with(compose.density) { 100.dp.toPx() })
            asked.shouldBeEmpty()
            free = true
            position.finger("Bread", drag) {}.start()
            lifts shouldContainExactly listOf("Apple", "Bread")
        }
    }

    @Test
    fun `another row's finger that is taken away does not give up the held row`() {
        val position = positionOverRows()
        var drops = 0
        var cancels = 0
        val drag = DragCallbacks(lift = { true }, drop = { drops++ }, cancel = { cancels++ })
        compose.runOnIdle {
            val held = position.finger("Apple", drag) {}
            held.start()
            position.finger("Cheese", drag) {}.cancel()
            held.end()
        }
        cancels shouldBe 0
        drops shouldBe 1
    }

    @Test
    fun `a handle that leaves with the finger on it gives the finger up`() {
        var cancels = 0
        compose.setContent {
            if (composed) {
                val finger = Finger(start = {}, by = {}, end = {}, cancel = { cancels++ })
                Box(Modifier.size(100.dp).testTag("handle").dragged(finger))
            }
        }
        compose.onNodeWithTag("handle").performTouchInput {
            down(center)
            repeat(STEPS) { moveBy(Offset(0f, height / 4f)) }
        }
        compose.waitForIdle()
        composed = false
        compose.waitForIdle()
        cancels shouldBeGreaterThan 0
    }

    @Test
    @Config(qualifiers = "en-w320dp-h320dp")
    fun `a row taller than the list is shown from its top after a move`() {
        RuntimeEnvironment.setFontScale(2f)
        val tall = List(3) { TALL }.joinToString(" ")
        show(listOf(tall, "Row 2", "Row 3").mapIndexed { at, name -> item(name, at + 1L) })
        val actions = compose.onNodeWithText(tall).fetchSemanticsNode().config[SemanticsActions.CustomActions]
        compose.runOnIdle { actions.first { it.label == "Move down" }.action() }
        compose.mainClock.advanceTimeBy(5_000)
        compose.waitForIdle()
        orders.moved.size shouldBe 1
        (top(tall) >= listBounds.top) shouldBe true
    }

    @Test
    fun `with Missing on a row is dragged among the rows shown`() {
        show(ITEMS.map { if (it.name == "Bread") it.copy(have = true) else it })
        compose.onNodeWithText("Missing").performClick()
        compose.waitForIdle()
        val height = top("Cheese") - top("Apple")
        dragBy("Apple", height * 1.2f)
        lift("Apple")
        (top("Cheese") < top("Apple")) shouldBe true
        (top("Apple") < top("Dates")) shouldBe true
        HandOrder(
            ITEMS.map { it.id },
            orders.moved
                .single()
                .second.places,
        ).sort(ITEMS)
            .map { it.name } shouldContainExactly listOf("Bread", "Cheese", "Apple", "Dates")
    }

    /** Sixteen rows of which the fifth is much taller, with the font at 200 %. */
    private fun showWithATallRow() {
        RuntimeEnvironment.setFontScale(2f)
        show((1..16).map { item(if (it == 5) TALL else "Row $it", it.toLong()) })
    }

    private val listBounds get() = compose.onNodeWithTag(OPEN_LIST_ITEMS_TAG).getBoundsInRoot()

    /** Drags [name] until its handle's middle is at [edge], so that the list scrolls, and lets go. */
    private fun dragToTheEdge(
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
        lift(name)
    }

    /** The names in the order the one move written gives them. */
    private fun movedNames(): List<String> {
        val rows = (1..16).map { item(if (it == 5) TALL else "Row $it", it.toLong()) }
        val places =
            orders.moved
                .single()
                .second.places
        return HandOrder(rows.map { it.id }, places).sort(rows).map { it.name }
    }

    @Test
    @Config(qualifiers = "en-w360dp-h600dp")
    fun `a row dragged to the bottom edge is scrolled past a tall row and stays in view`() {
        showWithATallRow()
        dragToTheEdge("Row 1", listBounds.bottom - 1.dp)
        movedNames().last() shouldBe "Row 1"
    }

    @Test
    @Config(qualifiers = "en-w360dp-h600dp")
    fun `a row dragged to the top edge is scrolled past a tall row and stays in view`() {
        showWithATallRow()
        compose.onNodeWithTag(OPEN_LIST_ITEMS_TAG).performScrollToIndex(4)
        // Most of the tall row is above the list's top edge
        val cut = with(compose.density) { (compose.onNodeWithText(TALL).getBoundsInRoot().height * 0.4f).toPx() }
        compose.onNodeWithTag(OPEN_LIST_ITEMS_TAG).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, cut) }
        compose.waitForIdle()
        dragToTheEdge("Row 7", listBounds.top + 1.dp)
        movedNames().first() shouldBe "Row 7"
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

    // M2-412.5: with the Offline bar over the bottom of the list, a held row scrolls it from above the bar
    @Test
    @Config(qualifiers = "en-w360dp-h640dp")
    fun `offline, a row dragged down scrolls the list before it is under the bar`() {
        banner = BannerState.Offline
        show(LONG)
        holdAbove(barTop(), IN_ZONE)
        compose.onNodeWithText("Row 30").assertIsDisplayed()
        compose.onNodeWithText("Row 1").getBoundsInRoot().bottom shouldBeLessThan barTop()
    }

    @Test
    @Config(qualifiers = "en-w360dp-h640dp")
    fun `offline, a held row farther from the bar than the zone leaves the list where it is`() {
        banner = BannerState.Offline
        show(LONG)
        val before = top("Row 2")
        holdAbove(barTop(), OUT_OF_ZONE)
        // Row 2 has made room, one row up, and no more
        top("Row 2") shouldBe before - (top("Row 3") - top("Row 2"))
        compose.onNodeWithText("Row 30").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "en-w360dp-h640dp")
    fun `without the bar, a held row where the bar would be leaves the list where it is`() {
        banner = BannerState.Offline
        show(LONG)
        val bar = barTop()
        banner = BannerState.None
        compose.waitForIdle()
        holdAbove(bar, IN_ZONE)
        compose.onNodeWithText("Row 30").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "en-w360dp-h640dp")
    fun `the bar that comes while a row is held above it scrolls the list`() {
        banner = BannerState.Offline
        show(LONG)
        val bar = barTop()
        banner = BannerState.None
        compose.waitForIdle()
        holdAbove(bar, IN_ZONE)
        banner = BannerState.Offline
        compose.waitForIdle()
        compose.onNodeWithText("Row 30").assertIsDisplayed()
    }

    private fun barTop() = compose.onNodeWithTag(OFFLINE_BANNER_TAG).getBoundsInRoot().top

    /** Drags Row 1 until it ends [gap] above [edge], and holds it there. */
    private fun holdAbove(
        edge: Dp,
        gap: Dp,
    ) {
        val row = compose.onNode(hasText("Row 1") and hasClickAction()).getBoundsInRoot()
        // The drag swallows the touch slop
        val by = with(compose.density) { (edge - gap - row.bottom).toPx() } + slop
        handle("Row 1").performTouchInput {
            down(center)
            repeat(STEPS) { moveBy(Offset(0f, by / STEPS)) }
        }
        compose.waitForIdle()
    }

    private companion object {
        val LONG = (1..30).map { item("Row $it", it.toLong()) }
        val IN_ZONE = 8.dp
        val OUT_OF_ZONE = 24.dp
        const val TALL = "Angel with trumpet and two small stars, gold-plated, a gift from grandmother in 1986"
        const val STEPS = 20
    }
}
