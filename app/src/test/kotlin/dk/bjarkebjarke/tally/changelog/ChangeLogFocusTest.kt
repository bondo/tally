package dk.bjarkebjarke.tally.changelog

import android.content.Context
import android.provider.Settings
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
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
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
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
import kotlinx.coroutines.launch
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

    private val marks = FocusMarks()

    private var inputMode: InputModeManager? = null

    private fun show(
        rows: List<LogRow>,
        notice: (@Composable () -> Unit)? = null,
    ) = compose.setContent {
        inputMode = LocalInputModeManager.current
        TallyTheme(false) {
            CompositionLocalProvider(LocalIndication provides marks) {
                ChangeLogLines(
                    LogText(rows, LogEnd.More(null)),
                    "Groceries",
                    emptyMap(),
                    zone,
                    today,
                    {},
                    modifier = Modifier.onFocusChanged { if (it.hasFocus) gained++ },
                    notice = notice,
                    focusLine = focusLine,
                    onFocus = {
                        focused++
                        focusLine = null
                    },
                )
            }
        }
    }

    private fun keyboard() = compose.runOnIdle { inputMode?.requestInputMode(InputMode.Keyboard) shouldBe true }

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

    // From review R1-01 of #1887.
    @Test
    @OptIn(ExperimentalTestApi::class)
    fun theFocusedRunUnfoldsAtTheFirstEnter() {
        val run = LogRow.Run(Who.Me, RunKind.Ticked, listOf("Milk", "Bread", "Eggs").map(::line), true)
        show(listOf(run))
        keyboard()
        focus("log/Bread")

        compose.onRoot().performKeyInput { pressKey(Key.Enter) }

        compose.onNodeWithText("Eggs", substring = true).assertExists()
        compose
            .onNode(
                hasText("3 items", substring = true),
            ).assert(SemanticsMatcher.keyIsDefined(SemanticsActions.Collapse))
    }

    @Test
    fun aFocusedLineShowsThatItHasTheFocus() {
        show(listOf(single("Tea")))
        keyboard()

        focus("log/Tea")

        marks.focused.size shouldBe 1
    }

    @Test
    fun aFocusedItemOfAnUnfoldedRunShowsThatItHasTheFocus() {
        show(listOf(LogRow.Run(Who.Me, RunKind.Ticked, listOf("Milk", "Bread", "Eggs").map(::line), true)))
        compose.onNodeWithText("3 items", substring = true).performClick()
        keyboard()

        focus("log/Bread")

        marks.focused.size shouldBe 1
    }

    // From review R1-02 of #1887: the notice is one more item above the rows.
    @Test
    fun theLineAskedForIsBroughtToTheTopBelowANoticeToo() {
        show(long, notice = { Text("Notice") })

        focus("log/Item 15")

        theFocused("Item 15").getBoundsInRoot().top shouldBe 0.dp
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

/** An indication that only keeps which of the things it is on show the focus now. */
private class FocusMarks : IndicationNodeFactory {
    val focused = mutableSetOf<FocusInteraction.Focus>()

    override fun create(interactionSource: InteractionSource): DelegatableNode =
        object : Modifier.Node() {
            override fun onAttach() {
                coroutineScope.launch {
                    interactionSource.interactions.collect {
                        if (it is FocusInteraction.Focus) focused += it
                        if (it is FocusInteraction.Unfocus) focused -= it.focus
                    }
                }
            }
        }

    override fun equals(other: Any?) = other === this

    override fun hashCode() = 0
}

private infix fun Int.change(to: Int) = YearChange(this, to)
