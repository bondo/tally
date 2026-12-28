package dk.bjarkebjarke.tally.domain.list

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.map
import io.kotest.property.arbitrary.orNull
import io.kotest.property.checkAll
import java.time.Instant

// trace: M2-344 ITEM-05.1 ITEM-05.2

private fun item(
    id: String,
    name: String,
    have: Boolean = false,
    year: Int? = null,
    created: Long = 0,
) = ListItem(id, name, have, year, null, "u", Instant.ofEpochSecond(created), Instant.EPOCH, "u")

private val itemArb: Arb<ListItem> =
    Arb.bind(
        Arb.element("a", "A", "æble", "Æ", "ø", "å", "z", "é", "e", "Item 2", "Item 10", "item 02", " b  c "),
        Arb.boolean(),
        Arb.int(1900..1903).orNull(0.3),
        Arb.int(0..3),
    ) { name, have, year, created -> item("", name, have, year, created.toLong()) }

/** Reports of one list: ids repeat from report to report, so items are renamed, ticked, added and removed. */
private val reportsArb: Arb<List<List<ListItem>>> =
    Arb.list(Arb.list(itemArb, 0..8).map { l -> l.mapIndexed { i, x -> x.copy(id = "i$i") } }, 1..6)

class ItemSorterTest :
    FunSpec({
        test("one sorter gives the order of the plain sort over any reports of a list, also when the kind changes") {
            checkAll(reportsArb, Arb.list(Arb.element(ListKind.PLAIN, ListKind.COLLECTION), 6..6)) { reports, kinds ->
                val sorter = ItemSorter()
                reports.forEachIndexed { i, items ->
                    sorter.sort(kinds[i], items) shouldBe sortItems(kinds[i], items)
                    sorter.sort(kinds[i], items) shouldBe sortItems(kinds[i], items)
                }
            }
        }

        test("the same items are not sorted again") {
            var sorts = 0
            val sorter = ItemSorter(onSort = { sorts++ })
            val items = listOf(item("1", "b"), item("2", "a"))
            sorter.sort(ListKind.PLAIN, items)
            sorter.sort(ListKind.PLAIN, items)
            sorter.sort(ListKind.PLAIN, items.map { it.copy() })
            sorts shouldBe 1
        }

        test("a changed item and another kind are sorted again") {
            var sorts = 0
            val sorter = ItemSorter(onSort = { sorts++ })
            val items = listOf(item("1", "b"), item("2", "a"))
            sorter.sort(ListKind.PLAIN, items)
            sorter.sort(ListKind.PLAIN, listOf(items[0].copy(have = true), items[1]))
            sorter.sort(ListKind.COLLECTION, listOf(items[0].copy(have = true), items[1]))
            sorts shouldBe 3
        }

        test("a name's key is made once, again only for a new or changed name") {
            val keys = mutableListOf<String>()
            val sorter = ItemSorter(onKey = { keys += it })
            val items = listOf(item("1", "b"), item("2", "a"), item("3", "a"))
            sorter.sort(ListKind.PLAIN, items)
            keys shouldBe listOf("b", "a")
            keys.clear()
            sorter.sort(ListKind.PLAIN, listOf(items[0].copy(have = true), items[1], items[2]))
            keys shouldBe emptyList()
            sorter.sort(ListKind.PLAIN, listOf(items[0].copy(name = "c"), items[1], items[2], item("4", "d")))
            keys shouldBe listOf("c", "d")
            keys.clear()
            sorter.sort(ListKind.PLAIN, items) // "b" left with the report before, and so did its key
            keys shouldBe listOf("b")
        }
    })
