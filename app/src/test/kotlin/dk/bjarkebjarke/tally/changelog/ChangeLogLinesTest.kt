package dk.bjarkebjarke.tally.changelog

import android.content.Context
import android.provider.Settings
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertAll
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.Spacing
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemValues
import dk.bjarkebjarke.tally.domain.list.LineWhat
import dk.bjarkebjarke.tally.domain.list.LogEnd
import dk.bjarkebjarke.tally.domain.list.LogLine
import dk.bjarkebjarke.tally.domain.list.LogRow
import dk.bjarkebjarke.tally.domain.list.LogText
import dk.bjarkebjarke.tally.domain.list.RunKind
import dk.bjarkebjarke.tally.domain.list.StepMark
import dk.bjarkebjarke.tally.domain.list.Who
import io.kotest.matchers.shouldBe
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

// trace: M3-24.5.2 LIST-08.1 LIST-08.3 LIST-08.4 LIST-08.7 LIST-08.8 LIST-08.9
// trace: M3-24.5.6 LIST-08.5 LIST-08.6

private const val EN = "en-rGB-w360dp-h2000dp"
private const val DA = "da-rDK-w360dp-h2000dp"

private val zone = ZoneId.of("Europe/Copenhagen")
private val today = LocalDate.of(2026, 12, 10)

private fun at(time: String): Instant = Instant.parse("2026-12-10T$time:00+01:00")

private fun line(
    id: String,
    what: LineWhat,
    at: Instant? = at("08:40"),
    mark: StepMark? = null,
) = LogLine("log", id, at, mark, what)

private val ticked = LogRow.Single(Who.Member("anna"), line("t", LineWhat.Checked("Milk", have = true)))

private fun ticks(complete: Boolean = true) =
    LogRow.Run(
        Who.Member("anna"),
        RunKind.Ticked,
        listOf("Milk" to "08:52", "Bread" to "08:45", "Eggs" to "08:40").map { (name, time) ->
            line(name, LineWhat.Checked(name, have = true), at(time))
        },
        complete,
    )

private fun log(
    vararg rows: LogRow,
    end: LogEnd = LogEnd.SinceStart(null),
) = LogText(rows.toList(), end)

private val heading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)

/** M3-24.5.2 and .6: the lines of the log of changes, many in a row, the headings and what stands below them. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = EN)
class ChangeLogLinesTest {
    @get:Rule
    val compose = createComposeRule()

    private var older = 0

    @Before
    fun hours() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, "24")
    }

    private fun show(
        text: LogText,
        button: OlderButton = OlderButton.On,
        addedNothing: Boolean = false,
    ) = compose.setContent {
        TallyTheme(false) {
            ChangeLogLines(
                text,
                "Groceries",
                mapOf("anna" to "Anna"),
                zone,
                today,
                { older++ },
                onFocus = {},
                older = button,
                addedNothing = addedNothing,
            )
        }
    }

    private fun says(text: String) = compose.onNodeWithText(text, substring = true)

    @Test
    fun aLineIsReadAsOneUnderItsDay() {
        val added = LineWhat.Added(ItemValues(ItemFields("Dove", 1991, 2015), have = true, createdAt = null))
        show(
            log(
                LogRow.Day(today),
                LogRow.Single(Who.Me, line("a", added, at("09:31"), StepMark.Undo)),
                LogRow.Day(today.minusDays(1)),
                LogRow.Single(Who.Nobody, line("b", LineWhat.Removed("Juice"), mark = StepMark.Redo)),
            ),
        )

        compose.onNodeWithText("Groceries").assertExists()
        compose.onNodeWithText("Today").assert(heading)
        compose.onNodeWithText("Yesterday").assert(heading)
        says("You added “Dove”")
            .assert(hasTexts("Release year 1991", "Re-released 2015", "Ticked", "09:31", "With Undo"))
        says("“Juice” was removed").assert(hasTexts("08:40", "With Redo"))
    }

    @Test
    fun theListNameStandsClearOfWhatIsAbove() {
        show(log(ticked))

        compose.onNodeWithText("Groceries").getBoundsInRoot().top shouldBe Spacing.s
    }

    @Test
    fun notSentIsAHeadingAndTheLineHasNoTime() {
        show(log(LogRow.Day(null), LogRow.Single(Who.Me, line("a", LineWhat.Checked("Butter", true), at = null))))

        compose.onNodeWithText("Not sent yet").assert(heading)
        says("You ticked “Butter”")
            .assert(SemanticsMatcher("says only what was done") { it.texts() == listOf("You ticked “Butter”") })
    }

    @Test
    fun theIconTellsTheKindAndAnUndoOrRedoHasItsOwn() {
        fun icon(
            what: LineWhat,
            mark: StepMark? = null,
        ) = iconOf(line("a", what, mark = mark))
        val item = ItemValues(ItemFields("Dove", null, null), have = false, createdAt = null)

        icon(LineWhat.Added(item)) shouldBe R.drawable.ic_add
        icon(LineWhat.PutBack(item)) shouldBe R.drawable.ic_add
        icon(LineWhat.Removed("Dove")) shouldBe R.drawable.ic_delete
        icon(LineWhat.Checked("Dove", have = true)) shouldBe R.drawable.ic_check_box
        icon(LineWhat.Checked("Dove", have = false)) shouldBe R.drawable.ic_check_box_outline_blank
        icon(LineWhat.Renamed("Dove", "White dove", null, null)) shouldBe R.drawable.ic_edit
        icon(LineWhat.Changed(null, null, null)) shouldBe R.drawable.ic_edit
        icon(LineWhat.ListRenamed("Food", "Shopping")) shouldBe R.drawable.ic_edit
        icon(LineWhat.Removed("Dove"), StepMark.Undo) shouldBe R.drawable.ic_undo
        icon(LineWhat.Removed("Dove"), StepMark.Redo) shouldBe R.drawable.ic_redo
    }

    @Test
    fun theCreatorsDividerSaysWhoSeesWhatIsBelow() {
        show(log(LogRow.OnlyYou(LocalDate.of(2026, 12, 1))))

        says("Only you can see the changes below").assertExists()
    }

    @Test
    fun manyInARowUnfoldsAndFoldsWithATap() {
        show(log(LogRow.Day(today), ticks()))

        says("Anna ticked 3 items").assert(hasTexts("“Milk”, “Bread”, “Eggs”", "08:40–08:52"))
        compose.onNodeWithText("Bread").assertDoesNotExist()
        says("Anna ticked 3 items").assert(SemanticsMatcher.keyIsDefined(SemanticsActions.Expand))

        says("Anna ticked 3 items").performClick()

        compose.onNodeWithText("Bread", substring = false).assert(hasTexts("08:45"))
        // Unfolded, the items stand below: the line no longer names them.
        says("“Milk”, “Bread”, “Eggs”").assertDoesNotExist()
        says("Anna ticked 3 items").assert(SemanticsMatcher.keyIsDefined(SemanticsActions.Collapse))
        says("Anna ticked 3 items").performSemanticsAction(SemanticsActions.Collapse)
        compose.onNodeWithText("Bread").assertDoesNotExist()
        says("“Milk”, “Bread”, “Eggs”").assertExists()

        // TalkBack's action unfolds too, and a tap folds.
        says("Anna ticked 3 items").performSemanticsAction(SemanticsActions.Expand)
        compose.onNodeWithText("Bread").assertExists()
        says("Anna ticked 3 items").performClick()
        compose.onNodeWithText("Bread").assertDoesNotExist()
    }

    @Test
    fun anUnfoldedAddedItemShowsItsYearsAndThatItWasTicked() {
        val values = ItemValues(ItemFields("Star", 1985, 2015), have = true, createdAt = null)
        val added =
            LogRow.Run(
                Who.Me,
                RunKind.Added,
                listOf("a", "b", "c").map { line(it, LineWhat.Added(values)) },
                complete = true,
            )
        show(log(added))

        says("You added 3 items").performClick()

        compose
            .onAllNodesWithText("Star", substring = false)
            .assertAll(hasTexts("Release year 1985", "Re-released 2015", "Ticked", "08:40"))
    }

    @Test
    fun aRunThatIsNotAllLoadedSaysSeveral() {
        show(log(ticks(complete = false), end = LogEnd.More(null)))

        says("Anna ticked several items").assertExists()
    }

    @Test
    fun anUnfoldedRunStaysUnfoldedWhenTheScreenIsRecreatedAndWhenOlderOnesJoinIt() {
        val restored = StateRestorationTester(compose)
        var rows = ticks()
        restored.setContent {
            TallyTheme(false) { ChangeLogLines(log(rows), "Groceries", emptyMap(), zone, today, {}, {}) }
        }
        says("3 items were ticked").performClick()
        rows = rows.copy(lines = rows.lines + line("Rice", LineWhat.Checked("Rice", true), at("08:30")))

        restored.emulateSavedInstanceStateRestore()

        compose.onNodeWithText("Rice").assertExists()
    }

    @Test
    fun whereTheLogStartsStandsBelowTheLastLine() {
        show(log(LogRow.Day(today), ticked, end = LogEnd.SinceShare(LocalDate.of(2026, 12, 1))))

        val last = says("Anna ticked “Milk”").fetchSemanticsNode().boundsInRoot
        val note = says("The list was shared on 1 December 2026").fetchSemanticsNode().boundsInRoot
        (note.top >= last.bottom) shouldBe true
        says("older version of Tally").assertExists()
        compose.onNodeWithText("Show older").assertDoesNotExist()
    }

    @Test
    fun showOlderStandsWhileThereMayBeMore() {
        show(log(LogRow.Day(today), ticks(), end = LogEnd.More(at("08:00"))))

        compose.onNodeWithText("Show older").assertIsEnabled().performClick()

        older shouldBe 1
        says("No changes to show back to").assertDoesNotExist()
        says("older version of Tally").assertDoesNotExist()
    }

    @Test
    fun showOlderIsOffWhileOlderOnesLoad() {
        show(log(ticks(), end = LogEnd.More(null)), OlderButton.Off)

        compose.onNodeWithText("Show older").assertIsNotEnabled()
    }

    @Test
    fun showOlderIsGoneWhenTheLinesMayHaveGaps() {
        show(log(ticks(), end = LogEnd.More(null)), OlderButton.Gone)

        compose.onNodeWithText("Show older").assertDoesNotExist()
    }

    @Test
    fun aPageOfOnlyMovesSaysHowFarBackItLooked() {
        show(log(end = LogEnd.More(Instant.parse("2026-12-03T14:05:00+01:00"))))

        says("No changes to show back to 3 December, 14:05.")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        compose.onNodeWithText("Show older").assertExists()
    }

    @Test
    fun aTapUnfoldsOnlyThatRun() {
        val removed =
            LogRow.Run(
                Who.Me,
                RunKind.Removed,
                listOf("Salt", "Rice", "Oats").map { line(it, LineWhat.Removed(it)) },
                complete = true,
            )
        show(log(LogRow.Day(today), ticks(), removed))

        says("Anna ticked 3 items").performClick()

        compose.onNodeWithText("Bread").assertExists()
        compose.onNodeWithText("Rice").assertDoesNotExist()
    }

    @Test
    fun aLogSinceItsFirstRecordSaysFromWhichDate() {
        show(log(ticked, end = LogEnd.SinceStart(LocalDate.of(2026, 11, 20))))

        says("The log starts on 20 November 2026").assertExists()
    }

    @Test
    fun aTapThatAddedNoLineSaysHowFarBackItLookedBelowTheLines() {
        val more = LogEnd.More(Instant.parse("2026-12-03T14:05:00+01:00"))
        show(log(LogRow.Day(today), ticked, end = more), addedNothing = true)

        says("No changes to show back to 3 December, 14:05.").assertExists()
        compose.onNodeWithText("Show older").assertExists()
    }

    @Test
    fun manyInARowHasTheIconOfItsKind() {
        iconOf(RunKind.Ticked) shouldBe R.drawable.ic_check_box
        iconOf(RunKind.Unticked) shouldBe R.drawable.ic_check_box_outline_blank
        iconOf(RunKind.Added) shouldBe R.drawable.ic_add
        iconOf(RunKind.Removed) shouldBe R.drawable.ic_delete
    }

    @Test
    @Config(qualifiers = DA)
    fun theLinesAreInDanishToo() {
        show(log(LogRow.Day(today), ticked, ticks(), end = LogEnd.More(null)))

        compose.onNodeWithText("I dag").assertExists()
        says("Anna satte flueben ved 3 ting").assert(hasTexts("»Milk«, »Bread«, »Eggs«"))
        compose.onNodeWithText("Vis ældre").assertExists()
        says("Anna satte flueben ved »Milk«").assert(hasTexts("08.40"))
    }

    private fun SemanticsNode.texts() = config.getOrElse(SemanticsProperties.Text) { emptyList() }.map { it.text }

    /** The node's merged texts hold each of [parts]: TalkBack reads them in one go. */
    private fun hasTexts(vararg parts: String) =
        SemanticsMatcher("has ${parts.toList()}") { node ->
            val said = node.texts().joinToString(" ")
            parts.all { it in said }
        }
}
