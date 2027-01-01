package dk.bjarkebjarke.tally.changelog

import android.content.Context
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemValues
import dk.bjarkebjarke.tally.domain.list.LineWhat
import dk.bjarkebjarke.tally.domain.list.LogLine
import dk.bjarkebjarke.tally.domain.list.LogRow
import dk.bjarkebjarke.tally.domain.list.RunKind
import dk.bjarkebjarke.tally.domain.list.Who
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

// trace: M3-24.5.3 LIST-08.3 LIST-08.5 LIST-08.8
// trace: M3-24.5.5 LIST-08.5 LIST-08.9

private const val EN = "en-rGB"
private const val DA = "da-rDK"

private val zone = ZoneId.of("Europe/Copenhagen")
private val names = mapOf("anna" to "Anna")
private val whos = listOf(Who.Me, Who.Member("anna"), Who.Nobody)
private val today = LocalDate.of(2026, 12, 10)

private fun at(time: String): Instant = Instant.parse("2026-12-10T$time+01:00")

private fun item(
    name: String,
    release: Int? = null,
    reRelease: Int? = null,
    have: Boolean = false,
) = ItemValues(ItemFields(name, release, reRelease), have, createdAt = null)

private fun line(
    what: LineWhat,
    at: Instant? = at("08:40:00"),
) = LogLine("log", "entry", at, null, what)

private fun whatOf(
    kind: RunKind,
    name: String,
) = when (kind) {
    RunKind.Ticked -> LineWhat.Checked(name, have = true)
    RunKind.Unticked -> LineWhat.Checked(name, have = false)
    RunKind.Added -> LineWhat.Added(item(name))
    RunKind.Removed -> LineWhat.Removed(name)
}

private val items = listOf("Milk", "Bread", "Eggs", "Rice", "Tea")

/** A run of [size] lines, newest first, a minute apart, the newest at 08:52. */
private fun run(
    size: Int,
    kind: RunKind = RunKind.Ticked,
    who: Who = Who.Me,
    complete: Boolean = true,
    sent: Boolean = true,
) = LogRow.Run(
    who,
    kind,
    List(size) { n ->
        line(whatOf(kind, items.getOrElse(n) { "Item $n" }), if (sent) at("08:52:00").minusSeconds(60L * n) else null)
    },
    complete,
)

/** M3-24.5.3 and .5: many in a row, an unfolded item and the day headings (flow.md 5.2), in English and Danish. */
@RunWith(RobolectricTestRunner::class)
class RunTextTest {
    @get:Rule
    val compose = createComposeRule()

    private val app = ApplicationProvider.getApplicationContext<Context>()

    private fun <T> said(
        hours: String = "24",
        texts: @Composable () -> T,
    ): T {
        Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, hours)
        val said = mutableListOf<T>()
        compose.setContent {
            val now = texts()
            SideEffect { said += now }
        }
        compose.waitForIdle()
        return said.last()
    }

    private fun whats(complete: Boolean) =
        said {
            RunKind.entries.map { kind ->
                whos.map { runText(run(12, kind, it, complete), names, zone).what }
            }
        }

    @Test
    @Config(qualifiers = EN)
    fun manyInARowInEnglish() {
        whats(complete = true) shouldBe
            listOf(
                listOf("You ticked 12 items", "Anna ticked 12 items", "12 items were ticked"),
                listOf("You unticked 12 items", "Anna unticked 12 items", "12 items were unticked"),
                listOf("You added 12 items", "Anna added 12 items", "12 items were added"),
                listOf("You removed 12 items", "Anna removed 12 items", "12 items were removed"),
            )
    }

    @Test
    @Config(qualifiers = DA)
    fun manyInARowInDanish() {
        whats(complete = true) shouldBe
            listOf(
                listOf(
                    "Du satte flueben ved 12 ting",
                    "Anna satte flueben ved 12 ting",
                    "Der blev sat flueben ved 12 ting",
                ),
                listOf(
                    "Du fjernede fluebenet ved 12 ting",
                    "Anna fjernede fluebenet ved 12 ting",
                    "Fluebenet blev fjernet ved 12 ting",
                ),
                listOf("Du tilføjede 12 ting", "Anna tilføjede 12 ting", "12 ting blev tilføjet"),
                listOf("Du fjernede 12 ting", "Anna fjernede 12 ting", "12 ting blev fjernet"),
            )
    }

    @Test
    @Config(qualifiers = EN)
    fun severalInEnglishWhenNotAllAreLoaded() {
        whats(complete = false) shouldBe
            listOf(
                listOf("You ticked several items", "Anna ticked several items", "Several items were ticked"),
                listOf("You unticked several items", "Anna unticked several items", "Several items were unticked"),
                listOf("You added several items", "Anna added several items", "Several items were added"),
                listOf("You removed several items", "Anna removed several items", "Several items were removed"),
            )
    }

    @Test
    @Config(qualifiers = DA)
    fun severalInDanishWhenNotAllAreLoaded() {
        whats(complete = false) shouldBe
            listOf(
                listOf(
                    "Du satte flueben ved flere ting",
                    "Anna satte flueben ved flere ting",
                    "Der blev sat flueben ved flere ting",
                ),
                listOf(
                    "Du fjernede fluebenet ved flere ting",
                    "Anna fjernede fluebenet ved flere ting",
                    "Fluebenet blev fjernet ved flere ting",
                ),
                listOf("Du tilføjede flere ting", "Anna tilføjede flere ting", "Flere ting blev tilføjet"),
                listOf("Du fjernede flere ting", "Anna fjernede flere ting", "Flere ting blev fjernet"),
            )
    }

    private fun threeNames() =
        said {
            listOf(
                run(3),
                run(3, complete = false),
                run(4),
                run(12),
                run(4, complete = false),
            ).map { runText(it, names, zone).names } +
                RunKind.entries.map { runText(run(3, it), names, zone).names }
        }

    @Test
    @Config(qualifiers = EN)
    fun theThreeNewestNamesInEnglish() {
        val three = "“Milk”, “Bread”, “Eggs”"
        threeNames() shouldBe
            listOf(three, three, "$three and 1 more", "$three and 9 more", "$three and more") + List(4) { three }
    }

    @Test
    @Config(qualifiers = DA)
    fun theThreeNewestNamesInDanish() {
        val three = "»Milk«, »Bread«, »Eggs«"
        threeNames() shouldBe
            listOf(three, three, "$three og 1 til", "$three og 9 til", "$three og flere") + List(4) { three }
    }

    private fun times() =
        said {
            // Three instants within 08:52, so only the texts are the same.
            val sameMinute =
                run(3).let { run ->
                    run.copy(lines = run.lines.mapIndexed { n, line -> line.copy(at = at("08:52:${50 - 20 * n}")) })
                }
            listOf(run(13), sameMinute, run(3, sent = false)).map { runText(it, names, zone).time }
        }

    @Test
    @Config(qualifiers = EN)
    fun theRangeOfTimesInEnglish() {
        times() shouldBe listOf("08:40–08:52", "08:52", null)
    }

    @Test
    @Config(qualifiers = DA)
    fun theRangeOfTimesInDanish() {
        times() shouldBe listOf("08.40–08.52", "08.52", null)
    }

    @Test
    @Config(qualifiers = EN)
    fun theRangeOfTimesOnATwelveHourPhone() {
        said(hours = "12") { runText(run(13), names, zone).time } shouldBe "8:40\u202Fam–8:52\u202Fam"
    }

    @Test
    @Config(qualifiers = EN)
    fun aMemberWithoutANameIsNotNamed() {
        said {
            listOf(true, false).map { runText(run(3, who = Who.Member("gone"), complete = it), names, zone).what }
        } shouldBe listOf("3 items were ticked", "Several items were ticked")
    }

    private fun unfolded() =
        said {
            listOf(
                line(LineWhat.Added(item("Star", 1985, 2015, have = true))),
                line(LineWhat.Added(item("Milk")), at = null),
                line(LineWhat.Checked("Milk", have = true)),
                line(LineWhat.Removed("Bread")),
            ).map { unfoldedText(it, zone) }
        }

    @Test
    @Config(qualifiers = EN)
    fun unfoldedItemsInEnglish() {
        unfolded() shouldBe
            listOf(
                LineText("Star", listOf("Release year 1985", "Re-released 2015", "Ticked"), "08:40"),
                LineText("Milk"),
                LineText("Milk", time = "08:40"),
                LineText("Bread", time = "08:40"),
            )
    }

    @Test
    @Config(qualifiers = DA)
    fun unfoldedItemsInDanish() {
        unfolded() shouldBe
            listOf(
                LineText("Star", listOf("Udgivelsesår 1985", "Genudgivet 2015", "Flueben sat"), "08.40"),
                LineText("Milk"),
                LineText("Milk", time = "08.40"),
                LineText("Bread", time = "08.40"),
            )
    }

    private fun headings() =
        said {
            listOf(
                today,
                today.minusDays(1),
                today.minusDays(2),
                LocalDate.of(2026, 1, 1),
                LocalDate.of(2025, 11, 20),
                null,
            ).map { dayText(it, today) }
        }

    @Test
    @Config(qualifiers = EN)
    fun dayHeadingsInEnglish() {
        headings() shouldBe
            listOf(
                "Today",
                "Yesterday",
                "Tuesday 8 December",
                "Thursday 1 January",
                "Thursday, 20 November 2025",
                "Not sent yet",
            )
    }

    @Test
    @Config(qualifiers = DA)
    fun dayHeadingsInDanish() {
        headings() shouldBe
            listOf(
                "I dag",
                "I går",
                "Tirsdag 8. december",
                "Torsdag 1. januar",
                "Torsdag den 20. november 2025",
                "Ikke sendt endnu",
            )
    }

    /** New year: yesterday is still "Yesterday", the day before carries its year. */
    @Test
    @Config(qualifiers = EN)
    fun yesterdayAcrossTheYear() {
        val newYear = LocalDate.of(2027, 1, 1)
        said { listOf(newYear.minusDays(1), newYear.minusDays(2)).map { dayText(it, newYear) } } shouldBe
            listOf("Yesterday", "Wednesday, 30 December 2026")
    }
}
