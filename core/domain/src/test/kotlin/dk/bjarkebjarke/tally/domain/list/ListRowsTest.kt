package dk.bjarkebjarke.tally.domain.list

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.map
import io.kotest.property.checkAll
import java.time.Instant

private fun tl(
    id: String,
    by: String? = "me",
    shared: String? = null,
    updated: Long = 0,
    deleting: Boolean = false,
) = TallyList(
    id,
    ListKind.PLAIN,
    "n$id",
    by,
    shared,
    Instant.EPOCH,
    Instant.ofEpochSecond(updated),
    0,
    0,
    deleting,
)

private fun rows(
    lists: List<TallyList>,
    opened: Map<String, Long> = emptyMap(),
    names: Map<String, String> = emptyMap(),
) = ListRows.of(lists, opened, "me", names)

/** M2-29 (LIST-01): what each row of the Lists screen says, and in which order. */
class ListRowsTest :
    FunSpec({
        test("a private list is private with its stored progress") {
            rows(listOf(tl("a").copy(itemCount = 30, haveCount = 12))) shouldBe
                listOf(ListRow("a", "na", Progress(12, 30), Sharing.Private))
        }

        // trace: M2-80.3 LIST-01.8
        test("a row is read-only only when the stored schemaVersion is newer than the known one (M2-80.3)") {
            val known = ListSchema.KNOWN_VERSION.toLong()
            rows(listOf(tl("a").copy(schemaVersion = known + 1)))[0].readOnly shouldBe true
            rows(listOf(tl("a").copy(schemaVersion = known)))[0].readOnly shouldBe false
            rows(listOf(tl("a").copy(schemaVersion = known - 1)))[0].readOnly shouldBe false
            rows(listOf(tl("a").copy(schemaVersion = null)))[0].readOnly shouldBe false
        }

        test("a shared list of mine is shared without a creator") {
            rows(listOf(tl("a", shared = "h")))[0].sharing shouldBe Sharing.Shared(null)
        }

        test("a shared list by someone else names the creator from the members") {
            rows(listOf(tl("a", by = "u2", shared = "h")), names = mapOf("u2" to "Anna"))[0].sharing shouldBe
                Sharing.Shared("Anna")
        }

        test("a creator who is no member (left) or has a blank name shows no name, and an anonymised one neither") {
            rows(listOf(tl("a", by = "gone", shared = "h")))[0].sharing shouldBe Sharing.Shared(null)
            rows(listOf(tl("a", by = "u2", shared = "h")), names = mapOf("u2" to " "))[0].sharing shouldBe
                Sharing.Shared(null)
            rows(listOf(tl("a", by = null, shared = "h")))[0].sharing shouldBe Sharing.Shared(null)
        }

        test("a private list never shows a creator, even if the creator is known") {
            rows(listOf(tl("a", by = "u2")), names = mapOf("u2" to "Anna"))[0].sharing shouldBe Sharing.Private
        }

        test("last opened first, else the last change; lists being deleted are hidden") {
            val lists =
                listOf(tl("a", updated = 10), tl("b", updated = 20), tl("c", updated = 5), tl("d", deleting = true))
            rows(lists).map { it.id } shouldBe listOf("b", "a", "c")
            rows(lists, opened = mapOf("c" to 30_000L)).map { it.id } shouldBe listOf("c", "b", "a")
        }

        test("an old open loses to a newer change of another list; the time is in milliseconds") {
            val lists = listOf(tl("b", updated = 10), tl("c", updated = 1))
            rows(lists, opened = mapOf("c" to 5_000L)).map { it.id } shouldBe listOf("b", "c")
            rows(lists, opened = mapOf("c" to 10_001L)).map { it.id } shouldBe listOf("c", "b")
        }

        test("property: the rows are overviewOrder's lists in its order, one per list") {
            checkAll(
                Arb.list(Arb.int(0..50), 0..10).map { l ->
                    l.mapIndexed { i, u -> tl("i$i", updated = u.toLong()) }
                },
            ) {
                rows(it).map { r -> r.id } shouldBe overviewOrder(it, emptyMap()).map { l -> l.id }
            }
        }

        test("property: with times in milliseconds the rows follow overviewOrder; private holds when not shared") {
            checkAll(
                Arb.list(Arb.int(0..50), 0..10).map { l ->
                    l.mapIndexed { i, u -> tl("i$i", shared = if (u % 2 == 0) "h" else null, updated = u.toLong()) }
                },
                Arb.list(Arb.int(0..60_000), 0..10),
            ) { lists, times ->
                val opened = lists.zip(times).associate { (l, t) -> l.id to t.toLong() }
                val rows = rows(lists, opened)
                rows.map { r -> r.id } shouldBe
                    overviewOrder(lists, opened.mapValues { Instant.ofEpochMilli(it.value) }).map { l -> l.id }
                rows.forEach { r ->
                    (r.sharing == Sharing.Private) shouldBe
                        (lists.first { it.id == r.id }.sharedWith == null)
                }
            }
        }

        // trace: M2-31 ITEM-05.3
        test("the open list's sharing line: private, shared, shared by another member's name") {
            ListRows.sharingOf(tl("a"), "me", emptyMap()) shouldBe Sharing.Private
            ListRows.sharingOf(tl("a", shared = "h"), "me", emptyMap()) shouldBe Sharing.Shared(null)
            ListRows.sharingOf(tl("a", by = "ann", shared = "h"), "me", mapOf("ann" to "Anna")) shouldBe
                Sharing.Shared("Anna")
            ListRows.sharingOf(tl("a", by = "ann", shared = "h"), "me", mapOf("ann" to " ")) shouldBe
                Sharing.Shared(null)
            ListRows.sharingOf(tl("a", by = "me", shared = "h"), "me", mapOf("me" to "Me")) shouldBe
                Sharing.Shared(null)
            ListRows.sharingOf(tl("a", by = null, shared = "h"), "me", mapOf("ann" to "Anna")) shouldBe
                Sharing.Shared(null)
        }
    })
