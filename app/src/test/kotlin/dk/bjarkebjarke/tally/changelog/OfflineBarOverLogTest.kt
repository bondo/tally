package dk.bjarkebjarke.tally.changelog

import android.content.Context
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import dk.bjarkebjarke.tally.Sizes
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.connectivity.OFFLINE_BANNER_TAG
import dk.bjarkebjarke.tally.connectivity.readingOrder
import dk.bjarkebjarke.tally.connectivity.turnOnScreenReader
import dk.bjarkebjarke.tally.domain.list.LineWhat
import dk.bjarkebjarke.tally.domain.list.LogEnd
import dk.bjarkebjarke.tally.domain.list.LogLine
import dk.bjarkebjarke.tally.domain.list.LogRow
import dk.bjarkebjarke.tally.domain.list.LogText
import dk.bjarkebjarke.tally.domain.list.Who
import dk.bjarkebjarke.tally.home.Heard
import dk.bjarkebjarke.tally.openlist.dispatchSideNavigationBar
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.shouldBe
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate
import java.time.ZoneId

// trace: M2-412.2 SYNC-01.9

private fun line(name: String) = LogLine("log", name, null, null, LineWhat.Checked(name, have = true))

private val rows = listOf(LogRow.Day(null)) + (0..29).map { LogRow.Single(Who.Me, line("Item $it")) }

private val long = ChangeLogUiState.Shown(LogText(rows, LogEnd.SinceStart(null)))

private const val FAR = 100_000f

private val SIDE = 48.dp

/** M2-412.2 (wireframe 121): on the log of changes the bar, with its own words (66), lies over the bottom. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rGB-w360dp-h640dp")
class OfflineBarOverLogTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var state by mutableStateOf<ChangeLogUiState>(long)

    @Before
    fun hours() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, "24")
    }

    private fun show(first: ChangeLogUiState) {
        state = first
        compose.setContent {
            TallyTheme(false) {
                val day = LocalDate.of(2026, 12, 10)
                val zone = ZoneId.of("Europe/Copenhagen")
                ChangeLogScreen(state, "Groceries", emptyMap(), zone, day, Heard(), {}, {}, {}, {}, {})
            }
        }
        compose.waitForIdle()
    }

    private fun offline(on: Boolean) {
        state =
            when (val now = state) {
                is ChangeLogUiState.Shown -> now.copy(offline = on)
                is ChangeLogUiState.Failed -> now.copy(offline = on)
                else -> now
            }
        compose.waitForIdle()
    }

    private fun text(value: String) = compose.onNodeWithText(value, substring = true).getBoundsInRoot()

    private fun bar() = compose.onNodeWithTag(OFFLINE_BANNER_TAG).getBoundsInRoot()

    private fun list() = compose.onNode(hasScrollToIndexAction())

    private fun toTheEnd() {
        list().performScrollToNode(hasText("older version of Tally", substring = true))
        list().performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, FAR) }
        compose.waitForIdle()
    }

    private fun stays(bounds: () -> DpRect) {
        val before = bounds()
        listOf(true, false).forEach {
            offline(it)
            bounds() shouldBe before
        }
    }

    @Test
    fun `the list's name and the first line stay where they are when the bar comes and goes`() {
        show(long)
        stays { text("Groceries") }
        stays { text("“Item 0”") }
    }

    @Test
    fun `the end of a log stays, with the room of today and the bar under it`() {
        show(long)
        toTheEnd()
        val room = list().getBoundsInRoot().bottom - text("older version of Tally").bottom
        stays { text("older version of Tally") }
        offline(true)
        room shouldBe Sizes.fab * 3 + (bar().bottom - bar().top)
    }

    @Test
    fun `the message of a log that could not be read stays where it is`() {
        show(ChangeLogUiState.Failed(offline = false, retrying = false))
        stays { text("Could not read the changes") }
    }

    @Test
    fun `the message of a log without changes stays where it is`() {
        show(ChangeLogUiState.Shown(LogText(emptyList(), LogEnd.SinceStart(null))))
        stays { text("No changes recorded yet") }
    }

    @Test
    @Config(qualifiers = "da-rDK-w320dp-h400dp", fontScale = 2f)
    fun `a message of the log too long to stand clear of the bar can be scrolled clear of it`() {
        show(ChangeLogUiState.Failed(offline = true, retrying = false))
        compose.onNode(hasScrollAction()).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, FAR) }
        compose.waitForIdle()
        (text("Prøv igen").bottom <= bar().top).shouldBeTrue()
    }

    @Test
    fun `offline, a line that gets the focus is not left under the bar`() {
        show(long.copy(offline = true))
        val under = (0..29).first { text("“Item $it”").bottom > bar().top }
        state = long.copy(offline = true, firstNew = lineKey(line("Item $under")))
        compose.waitForIdle()
        val focused = compose.onNode(isFocused()).getBoundsInRoot()
        (focused.bottom <= bar().top).shouldBeTrue()
        (text("“Item $under”").bottom <= bar().top).shouldBeTrue()
    }

    @Test
    fun `without the bar, a focused line where the bar would be stays where it is`() {
        show(long.copy(offline = true))
        val top = bar().top
        offline(false)
        val low = (0..29).first { text("“Item $it”").bottom > top }
        val before = text("“Item $low”")
        state = long.copy(firstNew = lineKey(line("Item $low")))
        compose.waitForIdle()
        text("“Item $low”") shouldBe before
    }

    @Test
    @Config(fontScale = 2f)
    fun `the message of Show older stands above the bar and does not cover the button`() {
        val more = ChangeLogUiState.Shown(LogText(rows, LogEnd.More(null)), offline = true)
        show(more)
        list().performScrollToNode(hasText("Show older"))
        list().performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, FAR) }
        state = more.copy(problem = OlderProblem.NeedsConnection)
        compose.waitForIdle()
        val message = text("needs a connection")
        (message.bottom <= bar().top).shouldBeTrue()
        (text("Show older").bottom <= message.top).shouldBeTrue()
    }

    @Test
    fun `the bar stands clear of a navigation bar at either side`() {
        show(long.copy(offline = true))
        val inset = with(compose.density) { SIDE.roundToPx() }
        val screen = compose.onRoot().getBoundsInRoot().right
        compose.dispatchSideNavigationBar(inset, onLeft = true)
        compose.waitForIdle()
        bar().left shouldBe SIDE
        compose.dispatchSideNavigationBar(inset)
        compose.waitForIdle()
        bar().right shouldBe screen - SIDE
    }

    @Test
    fun `TalkBack reads the Offline bar last`() {
        compose.turnOnScreenReader()
        show(ChangeLogUiState.Shown(LogText(rows.take(3), LogEnd.SinceStart(null)), offline = true))
        val after = compose.readingOrder()
        val bar = compose.onNodeWithText("Offline", substring = true).fetchSemanticsNode().id
        after[bar] shouldBe null
        listOf("Changes", "Groceries", "“Item 1”", "older version of Tally").forEach { value ->
            val node = if (value == "Changes") compose.onNodeWithText(value) else compose.onNodeWithText(value, true)
            generateSequence(node.fetchSemanticsNode().id) { after[it] }.contains(bar).shouldBeTrue()
        }
    }
}
