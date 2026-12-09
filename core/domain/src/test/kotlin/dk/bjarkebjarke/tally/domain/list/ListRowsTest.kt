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

        test("property: the rows are overviewOrder's lists in its order, one per list") {
            checkAll(
                Arb.list(Arb.int(0..50), 0..10).map { l ->
                    l.mapIndexed { i, u -> tl("i$i", updated = u.toLong()) }
                },
            ) {
                rows(it).map { r -> r.id } shouldBe overviewOrder(it, emptyMap()).map { l -> l.id }
            }
        }
    })
