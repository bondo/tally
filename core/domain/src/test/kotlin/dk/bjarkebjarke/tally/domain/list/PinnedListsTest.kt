package dk.bjarkebjarke.tally.domain.list

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.long
import io.kotest.property.arbitrary.map
import io.kotest.property.arbitrary.pair
import io.kotest.property.arbitrary.set
import io.kotest.property.arbitrary.triple
import io.kotest.property.checkAll
import java.time.Instant

// trace: M2-197.1.1 LIST-05.1 LIST-05.2 LIST-05.6 LIST-05.7 LIST-07.1

private val listsArb =
    Arb.list(Arb.triple(Arb.element(ListKind.entries), Arb.int(0..5), Arb.boolean()), 0..12).map { drawn ->
        drawn.mapIndexed { i, (kind, n, deleting) ->
            val at = Instant.ofEpochSecond(n.toLong())
            TallyList("i$i", kind, "n$n", "me", null, Instant.EPOCH, at, 0, 0, deleting)
        }
    }

/** Ids of lists that may be there (i0..i11) and of lists that are not (i12..i20). */
private val pinnedArb = Arb.set(Arb.int(0..20).map { "i$it" }, 0..12)

/** Last-opened times of some of the lists, so both orders are tried on more than the update times. */
private val openedArb = Arb.map(Arb.int(0..11).map { "i$it" }, Arb.long(0L..5_000L), 0, 8)

private fun rows(
    lists: List<TallyList>,
    sort: ListSort,
    filter: ListTypeFilter = ListTypeFilter.ALL,
    opened: Map<String, Long> = emptyMap(),
) = ListRows.of(lists.shownBy(filter), opened, "me", emptyMap(), sort)

/** M2-197.1.1 (LIST-05): pinned lists come first, in the chosen order among themselves. */
class PinnedListsTest :
    FunSpec({
        test("a pinned list comes first and says so, and unpinned it is back in its place") {
            val lists = listOf("c", "a", "b").map { list(it) }
            val plain = rows(lists, ListSort.NAME)
            plain.map { it.id } shouldBe listOf("a", "b", "c")
            val pinned = pinnedFirst(plain, setOf("c"))
            pinned.map { it.id to it.pinned } shouldBe listOf("c" to true, "a" to false, "b" to false)
            pinnedFirst(plain, emptySet()) shouldBe plain // unpinned: the rows are built again from the chosen order
        }

        test("unpinning one of two leaves the other first") {
            val plain = rows(listOf("a", "b", "c").map { list(it) }, ListSort.NAME)
            pinnedFirst(plain, setOf("c", "b")).map { it.id } shouldBe listOf("b", "c", "a")
            pinnedFirst(plain, setOf("b")).map { it.id } shouldBe listOf("b", "a", "c")
        }

        test("a pinned list that is no longer shared is not shown, and shared again it is pinned again") {
            val pins = setOf("c")
            val without = rows(listOf("a", "b").map { list(it) }, ListSort.NAME)
            pinnedFirst(without, pins) shouldBe without
            val again = rows(listOf("a", "b", "c").map { list(it) }, ListSort.NAME)
            pinnedFirst(again, pins).map { it.id to it.pinned } shouldBe
                listOf("c" to true, "a" to false, "b" to false)
        }

        test("property: nothing is lost or doubled, each half keeps the chosen order, and unknown ids do nothing") {
            val filters = Arb.element(ListTypeFilter.entries)
            val inputs = Arb.pair(Arb.element(ListSort.entries), openedArb)
            checkAll(listsArb, pinnedArb, inputs, filters) { lists, pinned, (sort, opened), filter ->
                val plain = rows(lists, sort, filter, opened)
                val shown = pinnedFirst(plain, pinned)
                val (top, rest) = plain.partition { it.id in pinned }
                shown.map { it.id } shouldBe (top + rest).map { it.id }
                shown.filter { it.pinned }.map { it.id } shouldBe top.map { it.id }
                shown.map { it.copy(pinned = false) } shouldBe (top + rest)
            }
        }

        test("a list can be pinned below the limit, and at the limit only when it is pinned already") {
            val almost = (1 until MAX_PINS).map { "p$it" }.toSet()
            canPin(almost, "new") shouldBe true
            val full = almost + "last"
            full.size shouldBe MAX_PINS
            canPin(full, "new") shouldBe false
            canPin(full, "last") shouldBe true
            canPin(full + "over", "new") shouldBe false
            canPin(emptySet(), "new") shouldBe true
            MAX_PINS shouldBe 500
        }
    })

private fun list(id: String) = TallyList(id, ListKind.PLAIN, id, "me", null, Instant.EPOCH, Instant.EPOCH, 0, 0)
