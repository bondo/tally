package dk.bjarkebjarke.tally.domain.export

import dk.bjarkebjarke.tally.domain.connectivity.ConnectionResult
import dk.bjarkebjarke.tally.domain.list.HandOrder
import dk.bjarkebjarke.tally.domain.list.ItemOrder
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.TallyList
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import io.kotest.property.Arb
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.enum
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.map
import io.kotest.property.arbitrary.shuffle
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

/** The item [id], which ends in the seconds it was added after [at]. */
private fun numbered(id: String) =
    item.copy(id = id, name = id, createdAt = at.plusSeconds(id.substringAfter('-').toLong()))

private suspend fun content(
    export: DataExport,
    format: ExportFormat,
) = ((export.prepare(format) as ConnectionResult.Done).value as ExportOutcome.Ready).file.content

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
            content(export, ExportFormat.Json) shouldBe Export.toJson(at, ordered)
            content(export, ExportFormat.Csv) shouldBe Export.toCsv(ordered)
        }

        // trace: M2-270.7.1 ITEM-08.13
        test("a list in My order is written in it, in both formats, and one beside it in today's order") {
            val (a, b, c) = listOf("a", "b", "c").map { item.copy(id = "id-$it", name = it) }
            val late = item.copy(id = "id-late", name = "aa")
            val order = HandOrder(listOf(b.id, a.id, c.id), mapOf(c.id to "1"))
            // late is in neither, so its createdAt puts it last; the phone's guess at the time of a does not move it.
            val mine = list.copy(sort = ItemOrder.HAND)
            val hand = ExportedList(mine, listOf(a, late, b, c), order, unconfirmed = setOf(a.id))
            val byName = ExportedList(list.copy(id = "lid-2", name = "Discs"), listOf(c, a, late, b))
            val export = DataExport({ true }, Source(ExportRead.Lists(listOf(hand, byName)))) { at }
            val ordered = listOf(hand.copy(items = listOf(c, b, a, late)), byName.copy(items = listOf(a, late, b, c)))

            content(export, ExportFormat.Json) shouldBe Export.toJson(at, ordered)
            content(export, ExportFormat.Csv) shouldBe Export.toCsv(ordered)
        }

        // trace: M2-270.7.1 ITEM-08.13
        test("an add the server has not confirmed is last, though this phone's clock is behind") {
            val old = item.copy(id = "id-old", name = "old")
            val added = item.copy(id = "id-new", name = "new", createdAt = at.minusSeconds(60))
            val mine = list.copy(sort = ItemOrder.HAND)
            val read = ExportedList(mine, listOf(added, old), HandOrder(emptyList(), emptyMap()), setOf(added.id))
            val export = DataExport({ true }, Source(ExportRead.Lists(listOf(read)))) { at }

            content(export, ExportFormat.Csv) shouldBe Export.toCsv(listOf(read.copy(items = listOf(old, added))))
        }

        // trace: M2-270.7.1 ITEM-08.13
        test("the file holds the items of a list in My order as the list shows them, whatever is in its order") {
            val ids = List(8) { "id-$it" }
            val place = Arb.element("1", "V", "Vz", "z", "0", "", "no place")
            checkAll(Arb.shuffle(ids), Arb.shuffle(ids), Arb.int(0..8), Arb.map(Arb.element(ids), place)) {
                answered,
                started,
                inStart,
                placed,
                ->
                val items = answered.map(::numbered)
                val order = HandOrder(started.take(inStart), placed)
                val mine = list.copy(sort = ItemOrder.HAND)
                val export =
                    DataExport({ true }, Source(ExportRead.Lists(listOf(ExportedList(mine, items, order))))) { at }

                content(export, ExportFormat.Csv) shouldBe Export.toCsv(listOf(ExportedList(mine, order.sort(items))))
            }
        }

        // trace: M2-270.7.1 ITEM-08.13
        test("a list set to My order whose order was not there is written in today's order") {
            val (a, b) = listOf("a", "b").map { item.copy(id = "id-$it", name = it) }
            val read = ExportedList(list.copy(sort = ItemOrder.HAND), listOf(b, a))
            val export = DataExport({ true }, Source(ExportRead.Lists(listOf(read)))) { at }

            content(export, ExportFormat.Csv) shouldBe Export.toCsv(listOf(read.copy(items = listOf(a, b))))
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
