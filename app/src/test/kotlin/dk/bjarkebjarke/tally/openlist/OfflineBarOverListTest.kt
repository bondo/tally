package dk.bjarkebjarke.tally.openlist

import android.accessibilityservice.AccessibilityServiceInfo
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityManager
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.DpRect
import dk.bjarkebjarke.tally.OpenListScreenNoOps
import dk.bjarkebjarke.tally.Sizes
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.connectivity.OFFLINE_BANNER_TAG
import dk.bjarkebjarke.tally.domain.connectivity.BannerState
import dk.bjarkebjarke.tally.domain.list.ItemFilter
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.Progress
import dk.bjarkebjarke.tally.domain.list.Sharing
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.floats.plusOrMinus
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant

// trace: M2-412.1 SYNC-01.4 SYNC-01.9

private val ROWS =
    (1..30).map { ListItem("$it", "Item $it", false, null, null, "u", Instant.EPOCH, Instant.EPOCH, "u") }

private fun loaded(
    rows: List<ListItem> = ROWS,
    filter: ItemFilter = ItemFilter.ALL,
    empty: Boolean = false,
) = OpenListUiState.Loaded(
    "Shop",
    ListKind.PLAIN,
    Progress(0, rows.size),
    Sharing.Private,
    rows,
    filter,
    empty,
)

/** M2-412.1 (choice A of M2-O11): the Offline bar lies over the bottom of the open list, and no row moves. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-w360dp-h640dp")
class OfflineBarOverListTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var banner by mutableStateOf(BannerState.None)
    private var moved by mutableStateOf<Moved?>(null)
    private lateinit var inputMode: InputModeManager

    private fun show(
        state: OpenListUiState,
        notice: OpenListNotice? = null,
    ) {
        compose.setContent {
            inputMode = LocalInputModeManager.current
            TallyTheme(false) {
                OpenListScreenNoOps(state, banner = banner, notice = notice, moved = moved)
            }
        }
        compose.waitForIdle()
    }

    private fun becomes(state: BannerState) {
        banner = state
        compose.waitForIdle()
    }

    private fun text(value: String) = compose.onNodeWithText(value).getBoundsInRoot()

    private fun bar() = compose.onNodeWithTag(OFFLINE_BANNER_TAG).getBoundsInRoot()

    private fun addItem() = text("Add item")

    private fun toTheEnd() {
        compose.onNodeWithTag(OPEN_LIST_ITEMS_TAG).performScrollToNode(hasText("Item 30"))
        compose
            .onNodeWithTag(OPEN_LIST_ITEMS_TAG)
            .performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, FAR) }
        compose.waitForIdle()
    }

    private fun stays(bounds: () -> DpRect) {
        val before = bounds()
        BannerState.entries.forEach {
            becomes(it)
            bounds() shouldBe before
        }
    }

    @Test
    fun `the first row stays where it is when the bar comes and goes`() {
        show(loaded())
        stays { text("Item 1") }
    }

    @Test
    fun `the last row of a list scrolled to its end stays where it is`() {
        show(loaded())
        toTheEnd()
        stays { text("Item 30") }
    }

    @Test
    fun `the last row of a list scrolled to its end is clear of the bar`() {
        banner = BannerState.Offline
        show(loaded())
        toTheEnd()
        (text("Item 30").bottom < bar().top).shouldBeTrue()
    }

    @Test
    fun `the room under the last row is that of today and the bar, with and without the bar`() {
        show(loaded())
        toTheEnd()
        val room = compose.onNodeWithTag(OPEN_LIST_ITEMS_TAG).getBoundsInRoot().bottom - row("Item 30").bottom
        becomes(BannerState.Offline)
        room shouldBe Sizes.fab * 2 + (bar().bottom - bar().top)
    }

    @Test
    @Config(qualifiers = "da-w360dp-h640dp", fontScale = 2f)
    fun `at 200 percent the last row stays and is clear of the bar`() {
        show(loaded())
        toTheEnd()
        stays { text("Item 30") }
        becomes(BannerState.Offline)
        (text("Item 30").bottom < bar().top).shouldBeTrue()
    }

    private fun row(name: String) = compose.onNode(hasText(name) and hasClickAction()).getBoundsInRoot()

    @Test
    fun `the message of an empty list stays where it is`() {
        show(loaded(emptyList(), empty = true))
        stays { text("This list is empty") }
    }

    @Test
    fun `the message of a filter that hides every item stays where it is`() {
        show(loaded(emptyList(), ItemFilter.HAVE))
        stays { text("You don't have any of these yet") }
    }

    @Test
    fun `the message of a list not on the phone stays where it is`() {
        show(OpenListUiState.NotOnPhone)
        becomes(BannerState.Offline)
        val offline = text(NOT_ON_PHONE)
        becomes(BannerState.Waiting)
        compose.onNodeWithText(NOT_ON_PHONE).assertDoesNotExist()
        becomes(BannerState.Offline)
        text(NOT_ON_PHONE) shouldBe offline
        // where it is with no bar: the middle of the space under the top bar, which is 64 dp high
        val middle =
            (
                64 +
                    compose
                        .onRoot()
                        .getBoundsInRoot()
                        .bottom.value
            ) / 2
        ((offline.top + offline.bottom).value / 2) shouldBe (middle plusOrMinus MIDDLE_SLACK)
    }

    @Test
    fun `the bar lies at the bottom of the screen and Add item stands above it`() {
        show(loaded())
        val online = addItem()
        becomes(BannerState.Offline)
        (addItem().bottom < bar().top).shouldBeTrue()
        (addItem().top < online.top).shouldBeTrue()
        (bar().top > text("Item 1").bottom).shouldBeTrue()
    }

    // as much of the last row shows as today: the message moves up as far as the row does
    @Test
    fun `a message with Undo stands above the bar and covers no more of the last row`() {
        show(loaded(), OpenListNotice.Removed(ROWS.first()))
        toTheEnd()
        val online = text("Undo").top - text("Item 30").bottom
        becomes(BannerState.Offline)
        (text("Undo").bottom < bar().top).shouldBeTrue()
        val shift = text("Undo").top - text("Item 30").bottom
        (shift < online).shouldBeTrue()
    }

    @Test
    fun `a row that gets the focus is not under the bar`() {
        show(loaded())
        becomes(BannerState.Offline)
        compose.runOnIdle { inputMode.requestInputMode(InputMode.Keyboard) }
        val under =
            ROWS.map { it.name }.first {
                compose.onAllNodes(hasText(it)).fetchSemanticsNodes().isNotEmpty() &&
                    text(it).bottom > bar().top
            }
        compose.onNodeWithText(under).performSemanticsAction(SemanticsActions.RequestFocus)
        compose.waitForIdle()
        compose.onNodeWithText(under).assertIsDisplayed()
        (text(under).bottom <= bar().top).shouldBeTrue()
    }

    @Test
    fun `a row moved into view is not under the bar`() {
        show(loaded())
        becomes(BannerState.Offline)
        val under =
            ROWS.first {
                compose.onAllNodes(hasText(it.name)).fetchSemanticsNodes().isNotEmpty() &&
                    text(it.name).bottom > bar().top
            }
        moved = Moved(under.id, under.name, ROWS.indexOf(under) + 1, ROWS.size, 1)
        compose.mainClock.advanceTimeBy(SHOWN_MS)
        compose.waitForIdle()
        (text(under.name).bottom <= bar().top).shouldBeTrue()
    }

    // Nit R5-01 of PR 1943: the order TalkBack reads in, as Compose hands it to Android
    @Test
    fun `TalkBack reads the Offline bar last`() {
        val manager = compose.activity.getSystemService(AccessibilityManager::class.java)
        shadowOf(manager).setEnabled(true)
        shadowOf(manager).setEnabledAccessibilityServiceList(listOf(AccessibilityServiceInfo()))
        show(loaded(ROWS.take(3)), OpenListNotice.Removed(ROWS.last()))
        becomes(BannerState.Offline)
        compose.mainClock.advanceTimeBy(SHOWN_MS)
        val after = readingOrder()
        val bar = id("Offline", substring = true)
        after[bar] shouldBe null
        listOf("Shop", "Item 1", "Item 3", "Add item", "Undo").forEach {
            generateSequence(id(it)) { node -> after[node] }.contains(bar).shouldBeTrue()
        }
    }

    private fun id(
        value: String,
        substring: Boolean = false,
    ) = compose.onNodeWithText(value, substring).fetchSemanticsNode().id

    /** Each node's id to the id of the node read after it. */
    private fun readingOrder(): Map<Int, Int> {
        val provider = composeView(compose.activity.window.decorView)!!.accessibilityNodeProvider
        val nodes = compose.onAllNodes(isAnything).fetchSemanticsNodes()
        return nodes
            .mapNotNull { node ->
                val info = provider.createAccessibilityNodeInfo(node.id) ?: return@mapNotNull null
                provider.addExtraDataToAccessibilityNodeInfo(node.id, info, BEFORE, null)
                info.extras
                    .getInt(BEFORE, NONE)
                    .takeIf { it != NONE }
                    ?.let { node.id to it }
            }.toMap()
    }

    private fun composeView(view: View): View? =
        if (view.javaClass.simpleName == "AndroidComposeView") {
            view
        } else {
            (view as? ViewGroup)?.let { group ->
                (0 until group.childCount).firstNotNullOfOrNull { composeView(group.getChildAt(it)) }
            }
        }

    private companion object {
        val isAnything = SemanticsMatcher("anything") { true }
        const val NONE = -1
        const val BEFORE = "android.view.accessibility.extra.EXTRA_DATA_TEST_TRAVERSALBEFORE_VAL"
        const val FAR = 100_000f
        const val SHOWN_MS = 5_000L
        const val MIDDLE_SLACK = 2f
        const val NOT_ON_PHONE =
            "The items of this list are not on this phone yet. It needs a connection."
    }
}
