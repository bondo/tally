package dk.bjarkebjarke.tally.domain.list

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.map
import io.kotest.property.arbitrary.pair
import io.kotest.property.arbitrary.set
import io.kotest.property.checkAll
import java.time.Instant

// trace: M2-199.1.1 LIST-06.2 LIST-06.6

private fun list(
    id: String,
    n: Int = 0,
) = TallyList(id, ListKind.PLAIN, "n$n", "me", null, Instant.EPOCH, Instant.ofEpochSecond(n.toLong()), 0, 0)

private val listsArb =
    Arb.list(Arb.int(0..5), 0..12).map { drawn -> drawn.mapIndexed { i, n -> list("i$i", n) } }

/** Ids of lists that may be there (i0..i11) and of lists that are not (i12..i20). */
private val idsArb = Arb.set(Arb.int(0..20).map { "i$it" }, 0..12)

private val valid = "a".repeat(20)

/** M2-199.1.1 (LIST-06): the archived lists are a part of their own, and the limit is the rules'. */
class ArchivedListsTest :
    FunSpec({
        test("the lists split into those archived and the others, none lost or doubled, each in the order given") {
            checkAll(listsArb, idsArb) { lists, archived ->
                val split = lists.byArchive(archived)
                split.archived shouldBe lists.filter { it.id in archived }
                split.current shouldBe lists.filterNot { it.id in archived }
                split.current + split.archived shouldContainExactlyInAnyOrder lists
            }
        }

        test("a list both pinned and archived is among the archived only, unpinned (N13)") {
            checkAll(listsArb, Arb.pair(idsArb, idsArb), Arb.element(ListSort.entries)) { lists, marks, sort ->
                val (pinned, archived) = marks
                val split = lists.byArchive(archived)
                val current = pinnedFirst(ListRows.of(split.current, emptyMap(), "me", emptyMap(), sort), pinned)
                val put = ListRows.of(split.archived, emptyMap(), "me", emptyMap(), sort)
                current.map { it.id }.filter { it in archived } shouldBe emptyList()
                put.map { it.id }.toSet() shouldBe lists.map { it.id }.toSet().intersect(archived)
                current.filter { it.pinned }.map { it.id }.toSet() shouldBe
                    lists.map { it.id }.toSet().intersect(pinned - archived)
            }
        }

        test("500 lists can be archived; one more cannot, one already archived can again") {
            val full = List(MAX_ARCHIVED) { "i$it" }.toSet()
            MAX_ARCHIVED shouldBe 500
            canArchive(full.drop(1).toSet(), "new") shouldBe true
            canArchive(full, "new") shouldBe false
            canArchive(full, "i0") shouldBe true
            canArchive(full + "over", "new") shouldBe false
            canArchive(emptySet(), "new") shouldBe true
        }

        test("a stored field of another type or with one wrong entry reads as none") {
            archivedIds(listOf(valid)) shouldBe setOf(valid)
            archivedIds(null) shouldBe emptySet()
            archivedIds(valid) shouldBe emptySet()
            archivedIds(mapOf(valid to true)) shouldBe emptySet()
            archivedIds(listOf(valid, "short")) shouldBe emptySet()
            archivedIds(listOf(valid, 1L)) shouldBe emptySet()
        }
    })
