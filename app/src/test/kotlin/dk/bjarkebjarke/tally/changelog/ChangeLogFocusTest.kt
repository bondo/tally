package dk.bjarkebjarke.tally.changelog

import android.content.Context
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.list.LineWhat
import dk.bjarkebjarke.tally.domain.list.LogEnd
import dk.bjarkebjarke.tally.domain.list.LogLine
import dk.bjarkebjarke.tally.domain.list.LogRow
import dk.bjarkebjarke.tally.domain.list.LogText
import dk.bjarkebjarke.tally.domain.list.RunKind
import dk.bjarkebjarke.tally.domain.list.Who
import dk.bjarkebjarke.tally.domain.list.YearChange
import dk.bjarkebjarke.tally.home.SEPARATOR_TAG
import io.kotest.matchers.floats.shouldBeLessThan
import io.kotest.matchers.shouldBe
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs

// trace: M3-24.5.11 LIST-08.6

private val zone = ZoneId.of("Europe/Copenhagen")
private val today = LocalDate.of(2026, 12, 10)

private fun line(name: String) = LogLine("log", name, null, null, LineWhat.Checked(name, have = true))

private fun single(name: String) = LogRow.Single(Who.Me, line(name))

private val long = List(30) { single("Item $it") }

/** M3-24.5.11: after "Show older" the focus goes to the first new line, and the dot before a wrapped fact. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rGB-w360dp-h640dp")
class ChangeLogFocusTest {
    @get:Rule
    val compose = createComposeRule()

    private var focused = 0
    private var focusLine by mutableStateOf<String?>(null)

    @Before
    fun hours() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, "24")
    }

    /** How often something in the log got the focus. */
    private var gained = 0

    private fun show(rows: List<LogRow>) =
        compose.setContent {
            TallyTheme(false) {
                ChangeLogLines(
                    LogText(rows, LogEnd.More(null)),
                    "Groceries",
                    emptyMap(),
                    zone,
                    today,
                    {},
                    modifier = Modifier.onFocusChanged { if (it.hasFocus) gained++ },
                    focusLine = focusLine,
                    onFocus = {
                        focused++
                        focusLine = null
                    },
                )
            }
        }

    private fun focus(key: String) {
        focusLine = key
        compose.waitForIdle()
    }

    private fun theFocused(text: String) = compose.onNode(isFocused() and hasAnyDescendant(hasText(text, true)), true)

    @Test
    fun theLineAskedForIsScrolledToAndKeepsTheFocus() {
        show(long)

        focus("log/Item 25")

        theFocused("Item 25").assertIsDisplayed()
        focused shouldBe 1
        theFocused("Item 25").assertIsFocused()
    }

    @Test
    fun aLineThatJoinedARunFocusesTheRun() {
        val run = LogRow.Run(Who.Me, RunKind.Ticked, listOf("Milk", "Bread", "Eggs").map(::line), true)
        show(listOf(run, single("Tea")))

        focus("log/Eggs")

        compose.onNode(isFocused()).assert(hasText("Milk", substring = true))
        focused shouldBe 1
    }

    @Test
    fun inAnUnfoldedRunTheFocusGoesToTheLineItself() {
        val names = List(20) { "Item $it" }
        show(listOf(LogRow.Run(Who.Me, RunKind.Ticked, names.map(::line), true)))
        compose.onNodeWithText("20 items", substring = true).performClick()

        focus("log/Item 18")

        theFocused("Item 18").assertIsDisplayed()
        compose.onAllNodes(isFocused() and hasAnyDescendant(hasText("20 items", true)), true).assertCountEquals(0)
    }

    // TalkBack is moved by the event of getting the focus, which a node that has it does not send again.
    @Test
    fun aSecondShowOlderThatJoinsTheSameRunMovesTheFocusToItAgain() {
        val run = LogRow.Run(Who.Me, RunKind.Ticked, listOf("Milk", "Bread", "Eggs").map(::line), true)
        show(listOf(run))

        focus("log/Bread")
        focus("log/Eggs")

        gained shouldBe 2
    }

    // From review R1-02 of #1827: the dot stands beside the first line of the fact that wraps after it.
    @Test
    @Config(qualifiers = "en-rGB-w240dp-h640dp", fontScale = 2f)
    fun theDotBeforeAWrappedFactStandsAtItsFirstLine() {
        val renamed = LineWhat.Renamed("Eggs", "Eggs from the farm shop", 1968 change 1986, 1990 change 2001)
        show(listOf(LogRow.Single(Who.Me, LogLine("log", "r", null, null, renamed))))

        val dot = compose.onNodeWithTag(SEPARATOR_TAG, useUnmergedTree = true).getBoundsInRoot()
        val fact = compose.onNodeWithText("Re-release", substring = true, useUnmergedTree = true).getBoundsInRoot()
        (fact.bottom - fact.top > 40.dp) shouldBe true
        abs((dot.top - fact.top).value) shouldBeLessThan 1f
    }
}

private infix fun Int.change(to: Int) = YearChange(this, to)
