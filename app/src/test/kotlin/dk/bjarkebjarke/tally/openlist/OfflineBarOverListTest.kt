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
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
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
import dk.bjarkebjarke.tally.R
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
// trace: M2-412.5 SYNC-01.4 SYNC-01.9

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
    private var screen by mutableStateOf<OpenListUiState>(OpenListUiState.Loading)

    private lateinit var input: InputModeManager

    private fun show(
        state: OpenListUiState,
        notice: OpenListNotice? = null,
    ) {
        screen = state
        compose.setContent {
            input = LocalInputModeManager.current
            TallyTheme(false) {
                OpenListScreenNoOps(screen, banner = banner, notice = notice, moved = moved, fetching = true)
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
    fun `the last row of a list scrolled to its end stays, with the room of today and the bar under it`() {
        show(loaded())
        toTheEnd()
        val room = compose.onNodeWithTag(OPEN_LIST_ITEMS_TAG).getBoundsInRoot().bottom - row("Item 30").bottom
        stays { text("Item 30") }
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

    @Test
    @Config(qualifiers = "da-w320dp-h400dp", fontScale = 2f)
    fun `a message too long to stand clear of the bar can be scrolled clear of it`() {
        banner = BannerState.Offline
        show(OpenListUiState.NotOnPhone)
        scrollsClear(R.string.open_list_not_on_phone)
        becomes(BannerState.Waiting)
        scrollsClear(R.string.open_list_fetching)
        screen = loaded(emptyList(), ItemFilter.HAVE)
        scrollsClear(R.string.open_list_have_none)
    }

    private fun scrollsClear(message: Int) {
        compose.waitForIdle()
        compose.onNode(hasScrollAction()).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, FAR) }
        val text = compose.onNodeWithText(compose.activity.getString(message)).getBoundsInRoot()
        (text.bottom <= bar().top).shouldBeTrue()
    }

    private fun row(name: String) = compose.onNode(hasText(name) and hasClickAction()).getBoundsInRoot()

    @Test
    fun `the message of an empty list stays where it is`() {
        show(loaded(emptyList(), empty = true))
        stays { text("This list is empty") }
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
    fun `offline, a row moved into view stands clear of Add item`() {
        banner = BannerState.Offline
        show(loaded())
        val cut = ROWS.first { row(it.name).bottom > addItem().top }
        moved = Moved(cut.id, cut.name, ROWS.indexOf(cut) + 1, ROWS.size, 1)
        compose.mainClock.advanceTimeBy(SHOWN_MS)
        compose.waitForIdle()
        (row(cut.name).bottom <= addItem().top && addItem().bottom < bar().top).shouldBeTrue()
    }

    // as much of the last row shows as today: the row stays, and the message moves up by the bar's height
    @Test
    fun `a message with Undo stands above the bar and covers no more of the last row`() {
        show(loaded(), OpenListNotice.Removed(ROWS.first()))
        toTheEnd()
        val online = text("Undo").top - text("Item 30").bottom
        becomes(BannerState.Offline)
        (text("Undo").bottom < bar().top).shouldBeTrue()
        val shift = text("Undo").top - text("Item 30").bottom
        shift shouldBe online - (bar().bottom - bar().top)
    }

    // M2-412.5: the row is in the list's own view, so only the bar is a reason to move it
    @Test
    fun `offline, a row that gets the focus is not left under the bar`() {
        banner = BannerState.Offline
        show(loaded())
        val under = ROWS.first { row(it.name).bottom > bar().top }
        focus(under.name)
        (row(under.name).bottom <= bar().top).shouldBeTrue()
    }

    @Test
    fun `without the bar, a focused row where the bar would be stays where it is`() {
        banner = BannerState.Offline
        show(loaded())
        val top = bar().top
        becomes(BannerState.None)
        val low = ROWS.first { row(it.name).bottom > top }
        val before = row(low.name)
        focus(low.name)
        row(low.name) shouldBe before
    }

    private fun focus(name: String) {
        // a row takes the focus from a keyboard or a switch, not in touch mode
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard) }
        compose.onNode(hasText(name) and hasClickAction()).performSemanticsAction(SemanticsActions.RequestFocus)
        compose.waitForIdle()
        compose.onNode(hasText(name) and hasClickAction()).assertIsFocused()
    }

    // M2-412.5: the line of a filter that hides every item counts as hidden under the bar (issue #1207, A-09)
    @Test
    @Config(qualifiers = "en-w360dp-h340dp")
    fun `offline, the line of a filter that hides every item is brought clear of the bar`() {
        banner = BannerState.Offline
        show(loaded(emptyList(), ItemFilter.HAVE).copy(readOnly = true))
        (text(compose.activity.getString(R.string.open_list_have_none)).bottom <= bar().top).shouldBeTrue()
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
