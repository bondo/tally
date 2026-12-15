package dk.bjarkebjarke.tally.domain.list

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.map
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll
import java.time.Instant

// trace: M2-96 LIST-01.6 LIST-01.7

private fun named(
    id: String,
    name: String,
    updated: Long = 0,
    deleting: Boolean = false,
) = TallyList(id, ListKind.PLAIN, name, "me", null, Instant.EPOCH, Instant.ofEpochSecond(updated), 0, 0, deleting)

private fun byName(
    lists: List<TallyList>,
    opened: Map<String, Instant> = emptyMap(),
) = overviewOrder(lists, opened, ListSort.NAME).map { it.id }

/** M2-96 (LIST-01.6, LIST-01.7): the Lists screen in Last opened or Name order. */
class ListSortTest :
    FunSpec({
        test("Last opened is the default and today's order") {
            val lists = listOf(named("a", "Z", 10), named("b", "A", 20))
            overviewOrder(lists, emptyMap()) shouldBe overviewOrder(lists, emptyMap(), ListSort.LAST_OPENED)
            overviewOrder(lists, emptyMap()).map { it.id } shouldBe listOf("b", "a")
        }

        test("Name sorts A to Z ignoring case, with æ, ø and å after z in that order (OQ-33)") {
            val lists =
                listOf("å", "ø", "æ", "z", "Banan", "apple", "Ål").mapIndexed { i, n -> named("i$i", n) }
            overviewOrder(lists, emptyMap(), ListSort.NAME).map { it.name } shouldBe
                listOf("apple", "Banan", "z", "æ", "ø", "å", "Ål")
        }

        test("Name ignores when a list was opened or changed") {
            val lists = listOf(named("a", "B", 99), named("b", "A", 1))
            byName(lists, mapOf("a" to Instant.ofEpochSecond(500))) shouldBe listOf("b", "a")
        }

        test("Name: equal names keep a stable order, by id; lists being deleted are hidden") {
            val lists = listOf(named("z", "Milk"), named("a", "milk"), named("m", "Gone", deleting = true))
            byName(lists) shouldBe listOf("a", "z")
            byName(lists.reversed()) shouldBe listOf("a", "z")
        }

        test("the rows follow the chosen order") {
            val lists = listOf(named("a", "Z", 10), named("b", "A", 5))
            ListRows.of(lists, emptyMap(), "me", emptyMap()).map { it.id } shouldBe listOf("a", "b")
            ListRows.of(lists, emptyMap(), "me", emptyMap(), ListSort.NAME).map { it.id } shouldBe listOf("b", "a")
        }

        test("a stored name is read back, and anything unknown or missing is Last opened") {
            ListSort.fromStored(ListSort.NAME.stored) shouldBe ListSort.NAME
            ListSort.fromStored(ListSort.LAST_OPENED.stored) shouldBe ListSort.LAST_OPENED
            ListSort.fromStored(null) shouldBe ListSort.LAST_OPENED
            ListSort.fromStored("newest") shouldBe ListSort.LAST_OPENED
            ListSort.fromStored("") shouldBe ListSort.LAST_OPENED
        }

        test("property: Name order is a permutation of the visible lists, sorted, and the same for any input order") {
            checkAll(Arb.list(Arb.string(0..6), 0..12).map { l -> l.mapIndexed { i, n -> named("i$i", n) } }) { lists ->
                val sorted = overviewOrder(lists, emptyMap(), ListSort.NAME)
                sorted.map { it.id }.sorted() shouldBe lists.map { it.id }.sorted()
                overviewOrder(lists.reversed(), emptyMap(), ListSort.NAME).map { it.id } shouldBe sorted.map { it.id }
                sorted.zipWithNext().forEach { (x, y) ->
                    (nameSortKey(x.name).compareLists(nameSortKey(y.name)) <= 0) shouldBe true
                }
            }
        }

        test("property: Name order does not depend on the opened times; Last opened does not depend on names") {
            checkAll(
                Arb.list(Arb.int(0..50), 0..10).map { l ->
                    l.mapIndexed { i, u -> named("i$i", "n${u % 5}", u.toLong()) }
                },
                Arb.list(Arb.int(0..60_000), 0..10),
            ) { lists, times ->
                val opened = lists.zip(times).associate { (l, t) -> l.id to Instant.ofEpochMilli(t.toLong()) }
                byName(lists, opened) shouldBe byName(lists)
                overviewOrder(lists.map { it.copy(name = "x") }, opened).map { it.id } shouldBe
                    overviewOrder(lists, opened).map { it.id }
            }
        }
    })

private fun List<Int>.compareLists(other: List<Int>): Int {
    for (i in 0 until minOf(size, other.size)) {
        val c = this[i].compareTo(other[i])
        if (c != 0) return c
    }
    return size.compareTo(other.size)
}
