package dk.bjarkebjarke.tally.domain.export

import dk.bjarkebjarke.tally.domain.connectivity.ConnectionResult
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.TallyList
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import io.kotest.property.Arb
import io.kotest.property.arbitrary.enum
import io.kotest.property.checkAll
import java.time.Instant

// trace: M2-28

private val at = Instant.parse("2026-12-12T08:00:00Z")
private val list = TallyList("lid-1", ListKind.PLAIN, "Films", "uid-secret", null, at, at, 1, 0)
private val item = ListItem("iid-1", "Alien", false, null, null, "uid-secret", at, at, "uid-secret")
private val read = listOf(ExportedList(list, listOf(item)))

private class Source(
    var answer: ExportRead,
) : ExportSource {
    var reads = 0

    override suspend fun read(): ExportRead {
        reads++
        return answer
    }
}

class DataExportTest :
    FunSpec({
        test("offline it reads nothing and says it needs a connection") {
            val source = Source(ExportRead.Lists(read))
            DataExport({ false }, source) { at }.prepare(ExportFormat.Json) shouldBe ConnectionResult.NeedsConnection
            source.reads shouldBe 0
        }

        test("online it reads once and serializes the format the user chose") {
            val source = Source(ExportRead.Lists(read))
            val export = DataExport({ true }, source) { at }
            export.prepare(ExportFormat.Json) shouldBe
                ConnectionResult.Done(
                    ExportOutcome.Ready(ExportFile("tally-export.json", "application/json", Export.toJson(at, read))),
                )
            export.prepare(ExportFormat.Csv) shouldBe
                ConnectionResult.Done(
                    ExportOutcome.Ready(ExportFile("tally-export.csv", "text/csv", Export.toCsv(read))),
                )
            source.reads shouldBe 2
        }

        // trace: M2-115
        test("each list's items are written in the app's order (ITEM-05), in both formats; lists stay as read") {
            fun named(
                name: String,
                year: Int? = null,
            ) = item.copy(id = "id-$name", name = name, releaseYear = year)
            // As the server may answer: no order. Plain goes by name (å after z); a collection by year, none last.
            val plain = ExportedList(list, listOf(named("Åse"), named("zebra", 2001), named("Alien")))
            val films =
                ExportedList(
                    list.copy(id = "lid-2", kind = ListKind.COLLECTION, name = "Discs"),
                    listOf(named("No year"), named("Alien", 2001), named("Zulu", 1964)),
                )
            val export = DataExport({ true }, Source(ExportRead.Lists(listOf(plain, films)))) { at }
            val ordered =
                listOf(
                    plain.copy(items = listOf(plain.items[2], plain.items[1], plain.items[0])),
                    films.copy(items = listOf(films.items[2], films.items[1], films.items[0])),
                )

            suspend fun content(format: ExportFormat) =
                ((export.prepare(format) as ConnectionResult.Done).value as ExportOutcome.Ready).file.content
            content(ExportFormat.Json) shouldBe Export.toJson(at, ordered)
            content(ExportFormat.Csv) shouldBe Export.toCsv(ordered)
        }

        // trace: M2-361 ITEM-05.1 ITEM-05.2
        test("a series without leading zeros is written by number, in both formats") {
            fun named(
                name: String,
                year: Int? = null,
            ) = item.copy(id = "id-$name", name = name, releaseYear = year)
            val series = ExportedList(list, listOf(named("Bind 10"), named("Bind 1"), named("Bind 2")))
            // ITEM-05.2: within one release year of a collection, and the year still comes first.
            val films =
                ExportedList(
                    list.copy(id = "lid-2", kind = ListKind.COLLECTION, name = "Discs"),
                    listOf(named("Del 10", 1990), named("Del 2", 1990), named("Del 30", 1980)),
                )
            val export = DataExport({ true }, Source(ExportRead.Lists(listOf(series, films)))) { at }
            val ordered =
                listOf(
                    series.copy(items = listOf(series.items[1], series.items[2], series.items[0])),
                    films.copy(items = listOf(films.items[2], films.items[1], films.items[0])),
                )

            suspend fun content(format: ExportFormat) =
                ((export.prepare(format) as ConnectionResult.Done).value as ExportOutcome.Ready).file.content
            content(ExportFormat.Json) shouldBe Export.toJson(at, ordered)
            content(ExportFormat.Csv) shouldBe Export.toCsv(ordered)
        }

        test("a failed read is a failure, not an empty file") {
            val export = DataExport({ true }, Source(ExportRead.Failed)) { at }
            export.prepare(ExportFormat.Csv) shouldBe ConnectionResult.Done(ExportOutcome.Failed)
        }

        test("no format's file carries a uid or an id") {
            checkAll(Arb.enum<ExportFormat>()) { format ->
                val done = DataExport({ true }, Source(ExportRead.Lists(read))) { at }.prepare(format)
                val content = ((done as ConnectionResult.Done).value as ExportOutcome.Ready).file.content
                content shouldNotContain "uid-secret"
                content shouldNotContain "iid-1"
                content shouldNotContain "lid-1"
            }
        }
    })
