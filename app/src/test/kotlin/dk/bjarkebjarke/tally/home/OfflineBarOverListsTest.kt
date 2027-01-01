package dk.bjarkebjarke.tally.home

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import dk.bjarkebjarke.tally.HomeScreenNoOps
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.Sizes
import dk.bjarkebjarke.tally.Spacing
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.connectivity.OFFLINE_BANNER_TAG
import dk.bjarkebjarke.tally.connectivity.readingOrder
import dk.bjarkebjarke.tally.connectivity.turnOnScreenReader
import dk.bjarkebjarke.tally.domain.connectivity.BannerState
import dk.bjarkebjarke.tally.domain.list.ListRow
import dk.bjarkebjarke.tally.domain.list.ListTypeFilter
import dk.bjarkebjarke.tally.domain.list.Progress
import dk.bjarkebjarke.tally.domain.list.Sharing
import dk.bjarkebjarke.tally.openlist.HomeNotice
import dk.bjarkebjarke.tally.openlist.OpenListNotice
import dk.bjarkebjarke.tally.openlist.dispatchSideNavigationBar
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// trace: M2-412.2.1 SYNC-01.4 SYNC-01.9

private val ROWS = (1..30).map { ListRow("$it", "List $it", Progress(1, 2), Sharing.Private) }

private const val FAR = 100_000f

private val SIDE = 48.dp

/** M2-412.2.1 (choice A of M2-O11, wireframe 121): on Lists and Archived the Offline bar lies over the bottom. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-w360dp-h640dp")
class OfflineBarOverListsTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var banner by mutableStateOf(BannerState.None)
    private var notice by mutableStateOf<HomeNotice?>(null)

    private lateinit var input: InputModeManager

    private fun lists(state: ListsUiState.Loaded) {
        compose.setContent {
            input = LocalInputModeManager.current
            TallyTheme(false) { HomeScreenNoOps(state = state.copy(banner = banner), notice = notice) }
        }
        compose.waitForIdle()
    }

    private fun archived() {
        compose.setContent {
            input = LocalInputModeManager.current
            TallyTheme(false) { ArchivedListsScreen(ROWS, {}, {}, {}, banner = banner, notice = notice) }
        }
        compose.waitForIdle()
    }

    private fun becomes(state: BannerState) {
        banner = state
        compose.waitForIdle()
    }

    private fun string(id: Int) = compose.activity.getString(id)

    private fun text(value: String) = compose.onNodeWithText(value).getBoundsInRoot()

    private fun row(name: String) = compose.onNode(hasText(name) and hasClickAction()).getBoundsInRoot()

    private fun bar() = compose.onNodeWithTag(OFFLINE_BANNER_TAG).getBoundsInRoot()

    private fun barHeight() = bar().bottom - bar().top

    private fun create() = text(string(R.string.lists_create))

    private fun list() = compose.onNode(hasScrollToIndexAction())

    private fun toTheEnd() {
        list().performScrollToNode(hasText("List 30"))
        list().performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, FAR) }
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
    fun `on Lists the first row stays where it is when the bar comes and goes`() {
        lists(ListsUiState.Loaded(ROWS))
        stays { row("List 1") }
    }

    @Test
    fun `on Lists the last row stays, with the room of today and the bar under it`() {
        lists(ListsUiState.Loaded(ROWS))
        toTheEnd()
        val room = list().getBoundsInRoot().bottom - row("List 30").bottom
        stays { row("List 30") }
        becomes(BannerState.Offline)
        room shouldBe Sizes.fab * 2 + barHeight()
    }

    @Test
    fun `on Archived lists the first row stays where it is when the bar comes and goes`() {
        archived()
        stays { row("List 1") }
    }

    @Test
    fun `on Archived lists the last row stays, with the room of today and the bar under it`() {
        archived()
        toTheEnd()
        val room = list().getBoundsInRoot().bottom - row("List 30").bottom
        stays { row("List 30") }
        becomes(BannerState.Offline)
        room shouldBe Spacing.s + barHeight()
    }

    @Test
    fun `Create list and a message stand above the bar`() {
        notice = HomeNotice(OpenListNotice.ListGone) {}
        banner = BannerState.Offline
        lists(ListsUiState.Loaded(ROWS))
        (create().bottom < bar().top).shouldBeTrue()
        (text(string(R.string.open_list_gone)).bottom < create().top).shouldBeTrue()
    }

    private fun staysCentred(
        state: ListsUiState.Loaded,
        message: Int,
    ) {
        lists(state)
        stays { text(string(message)) }
    }

    @Test
    fun `the message of no lists stays where it is`() {
        staysCentred(ListsUiState.Loaded(emptyList()), R.string.lists_empty_title)
    }

    @Test
    fun `the message of lists not on the phone stays where it is`() {
        staysCentred(ListsUiState.Loaded(emptyList(), notOnPhone = true), R.string.lists_not_on_phone)
    }

    @Test
    fun `the message of lists that could not be read stays where it is`() {
        staysCentred(ListsUiState.Loaded(emptyList(), failed = true), R.string.export_failed)
    }

    @Test
    fun `the message of no list of the type stays where it is`() {
        val state = ListsUiState.Loaded(emptyList(), type = ListTypeFilter.PLAIN, allHidden = true)
        staysCentred(state, R.string.lists_none_plain)
    }

    @Test
    fun `the message above the Archived row stays where it is`() {
        val state = ListsUiState.Loaded(emptyList(), type = ListTypeFilter.PLAIN, allHidden = true, archived = ROWS)
        staysCentred(state, R.string.lists_none_plain)
    }

    @Test
    @Config(qualifiers = "da-w320dp-h400dp", fontScale = 2f)
    fun `a message of Lists too long to stand clear of the bar can be scrolled clear of it`() {
        banner = BannerState.Offline
        lists(ListsUiState.Loaded(emptyList()))
        compose.onNode(hasScrollAction()).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, FAR) }
        compose.waitForIdle()
        (text(string(R.string.lists_empty_body)).bottom <= create().top).shouldBeTrue()
    }

    private fun focus(name: String) {
        // a row takes the focus from a keyboard or a switch, not in touch mode
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard) }
        compose.onNode(hasText(name) and hasClickAction()).performSemanticsAction(SemanticsActions.RequestFocus)
        compose.waitForIdle()
        compose.onNode(hasText(name) and hasClickAction()).assertIsFocused()
    }

    private fun focusedRowUnderTheBarComesClear() {
        val under =
            ROWS.first { row(it.name).bottom > bar().top }
        focus(under.name)
        (row(under.name).bottom <= bar().top).shouldBeTrue()
    }

    @Test
    fun `offline, a row of Lists that gets the focus is not left under the bar`() {
        banner = BannerState.Offline
        lists(ListsUiState.Loaded(ROWS))
        focusedRowUnderTheBarComesClear()
    }

    @Test
    fun `offline, a row of Archived lists that gets the focus is not left under the bar`() {
        banner = BannerState.Offline
        archived()
        focusedRowUnderTheBarComesClear()
    }

    private fun readLast(vararg before: String) {
        compose.waitForIdle()
        val after = compose.readingOrder()
        val bar = compose.onNodeWithText("Offline", substring = true).fetchSemanticsNode().id
        after[bar] shouldBe null
        before.forEach { value ->
            val first = compose.onNodeWithText(value).fetchSemanticsNode().id
            generateSequence(first) { after[it] }.contains(bar).shouldBeTrue()
        }
    }

    private fun withoutTheBarTheFocusedRowStays() {
        val top = bar().top
        becomes(BannerState.None)
        val low = ROWS.first { row(it.name).bottom > top }
        val before = row(low.name)
        focus(low.name)
        row(low.name) shouldBe before
    }

    @Test
    fun `without the bar, a focused row of Lists where the bar would be stays where it is`() {
        banner = BannerState.Offline
        lists(ListsUiState.Loaded(ROWS))
        withoutTheBarTheFocusedRowStays()
    }

    @Test
    fun `without the bar, a focused row of Archived lists where the bar would be stays where it is`() {
        banner = BannerState.Offline
        archived()
        withoutTheBarTheFocusedRowStays()
    }

    @Test
    fun `a message of Archived lists stands above the bar`() {
        notice = HomeNotice(OpenListNotice.ListGone) {}
        banner = BannerState.Offline
        archived()
        (text(string(R.string.open_list_gone)).bottom <= bar().top).shouldBeTrue()
    }

    // the bar is narrower then and takes more lines: the room follows it
    private fun standsClearOfTheSides(under: Dp) {
        val inset = with(compose.density) { SIDE.roundToPx() }
        val screen = compose.onRoot().getBoundsInRoot().right
        compose.dispatchSideNavigationBar(inset)
        compose.waitForIdle()
        bar().right shouldBe screen - SIDE
        compose.dispatchSideNavigationBar(inset, onLeft = true)
        compose.waitForIdle()
        bar().left shouldBe SIDE
        toTheEnd()
        list().getBoundsInRoot().bottom - row("List 30").bottom shouldBe under + barHeight()
    }

    @Test
    @Config(qualifiers = "da-w360dp-h1000dp", fontScale = 2f)
    fun `on Lists, the bar stands clear of a navigation bar at the side and has its room under the last row`() {
        banner = BannerState.Offline
        lists(ListsUiState.Loaded(ROWS))
        standsClearOfTheSides(Sizes.fab * 2)
    }

    @Test
    @Config(qualifiers = "da-w360dp-h1000dp", fontScale = 2f)
    fun `on Archived lists, the bar stands clear of a navigation bar at the side and has its room`() {
        banner = BannerState.Offline
        archived()
        standsClearOfTheSides(Spacing.s)
    }

    @Test
    fun `on Lists, TalkBack reads the Offline bar last`() {
        compose.turnOnScreenReader()
        banner = BannerState.Offline
        lists(ListsUiState.Loaded(ROWS.take(3)))
        readLast("Lists", "List 1", "List 3", "Create list")
    }

    @Test
    fun `on Archived lists, TalkBack reads the Offline bar last`() {
        compose.turnOnScreenReader()
        banner = BannerState.Offline
        archived()
        readLast("Archived", "List 1", "List 3")
    }
}
