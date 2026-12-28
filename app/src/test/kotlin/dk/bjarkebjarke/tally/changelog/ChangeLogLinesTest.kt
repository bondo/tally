package dk.bjarkebjarke.tally.changelog

import android.content.Context
import android.provider.Settings
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemValues
import dk.bjarkebjarke.tally.domain.list.LineWhat
import dk.bjarkebjarke.tally.domain.list.LogEnd
import dk.bjarkebjarke.tally.domain.list.LogLine
import dk.bjarkebjarke.tally.domain.list.LogRow
import dk.bjarkebjarke.tally.domain.list.LogText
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

private fun log(vararg rows: LogRow) = LogText(rows.toList(), LogEnd.SinceStart(null))

private val heading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)

/** M3-24.5.2: the lines of the log of changes, the headings. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = EN)
class ChangeLogLinesTest {
    @get:Rule
    val compose = createComposeRule()

    @Before
    fun hours() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, "24")
    }

    private fun show(text: LogText) =
        compose.setContent {
            TallyTheme(false) { ChangeLogLines(text, "Groceries", mapOf("anna" to "Anna"), zone, today) }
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
                LogRow.Single(Who.Nobody, line("b", LineWhat.Removed("Juice"))),
            ),
        )

        compose.onNodeWithText("Groceries").assertExists()
        compose.onNodeWithText("Today").assert(heading)
        compose.onNodeWithText("Yesterday").assert(heading)
        says("You added “Dove”")
            .assert(hasTexts("Release year 1991", "Re-released 2015", "Ticked", "09:31", "With Undo"))
        says("“Juice” was removed").assert(hasTexts("08:40"))
    }

    @Test
    fun notSentIsAHeadingAndTheLineHasNoTime() {
        show(log(LogRow.Day(null), LogRow.Single(Who.Me, line("a", LineWhat.Checked("Butter", true), at = null))))

        compose.onNodeWithText("Not sent yet").assert(heading)
        says("You ticked “Butter”")
            .assert(SemanticsMatcher("says only what was done") { it.texts() == listOf("You ticked “Butter”") })
    }

    @Test
    fun aRedoIsMarked() {
        show(log(LogRow.Single(Who.Me, line("a", LineWhat.Removed("Juice"), mark = StepMark.Redo))))

        says("You removed “Juice”").assert(hasTexts("With Redo"))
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
    @Config(qualifiers = DA)
    fun theLinesAreInDanishToo() {
        show(log(LogRow.Day(today), ticked))

        compose.onNodeWithText("I dag").assertExists()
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
