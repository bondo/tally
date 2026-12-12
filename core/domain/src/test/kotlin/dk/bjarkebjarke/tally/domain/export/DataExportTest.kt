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
