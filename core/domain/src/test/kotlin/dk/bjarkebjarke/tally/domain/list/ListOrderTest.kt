package dk.bjarkebjarke.tally.domain.list

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.Codepoint
import io.kotest.property.arbitrary.az
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.map
import io.kotest.property.arbitrary.orNull
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll
import java.time.Instant

// trace: M2-05 ITEM-05.1 ITEM-05.2 ITEM-05.6
// trace: M2-170 ITEM-05.6

private fun item(
    id: String,
    name: String,
    have: Boolean = false,
    year: Int? = null,
    created: Long = 0,
) = ListItem(id, name, have, year, null, "u", Instant.ofEpochSecond(created), Instant.EPOCH, "u")

private fun list(
    id: String,
    updated: Long,
    deleting: Boolean = false,
) = TallyList(id, ListKind.PLAIN, id, "u", null, Instant.EPOCH, Instant.ofEpochSecond(updated), 0, 0, deleting)

private fun names(items: List<ListItem>) = items.map { it.id }

private val itemArb: Arb<ListItem> =
    Arb.bind(
        Arb.string(
            1..4,
            io.kotest.property.arbitrary.Codepoint
                .az(),
        ),
        Arb.element("a", "A", "æ", "Æ", "ø", "å", "z", "b", "é", "e"),
        Arb.boolean(),
        Arb.int(1900..1905).orNull(0.3),
        Arb.int(1900..1905).orNull(0.5),
        Arb.int(0..3),
    ) { s, c, have, y, ry, created -> item("", s + c, have, y, created.toLong()).copy(reReleaseYear = ry) }

private val itemsArb: Arb<List<ListItem>> =
    Arb.list(itemArb, 0..12).map { l -> l.mapIndexed { i, x -> x.copy(id = "i$i") } }

class ListOrderTest :
    FunSpec({
        test("plain: sorted by name, case-blind, z < æ < ø < å") {
            val items =
                listOf(item("1", "Å"), item("2", "Ø"), item("3", "Æ"), item("4", "z"), item("5", "B"), item("6", "a"))
            names(sortItems(ListKind.PLAIN, items)) shouldBe listOf("6", "5", "4", "3", "2", "1")
        }

        test("plain: ties keep oldest createdAt first, then id") {
            val items =
                listOf(item("b", "Milk", created = 5), item("a", "milk", created = 9), item("c", "MILK", created = 5))
            names(sortItems(ListKind.PLAIN, items)) shouldBe listOf("b", "c", "a")
        }

        test("plain: accents on other Latin letters are ignored at the first level") {
            val items = listOf(item("1", "ecu", created = 2), item("2", "écu", created = 1), item("3", "ed"))
            names(sortItems(ListKind.PLAIN, items)) shouldBe listOf("2", "1", "3")
        }

        test("plain: a decomposed å equals a composed å and sorts after ø") {
            val items = listOf(item("1", "å"), item("2", "ø"))
            names(sortItems(ListKind.PLAIN, items)) shouldBe listOf("2", "1")
        }

        // R1-02: æ, ø and å must not tie with the literal characters { | }.
        test("plain: literal braces and pipes do not tie with the Danish letters") {
            val braces = listOf(item("1", "a{", created = 1), item("2", "aæ", created = 0))
            names(sortItems(ListKind.PLAIN, braces)) shouldBe listOf("1", "2")
            val pipes = listOf(item("1", "x|", created = 1), item("2", "xø", created = 0))
            names(sortItems(ListKind.PLAIN, pipes)) shouldBe listOf("1", "2")
            val curly = listOf(item("1", "z}", created = 1), item("2", "zå", created = 0))
            names(sortItems(ListKind.PLAIN, curly)) shouldBe listOf("1", "2")
        }

        // R1-03: letters with no canonical decomposition sort with their base letters.
        test("plain: letters without a canonical decomposition sort with their base letters") {
            names(sortItems(ListKind.PLAIN, listOf(item("1", "Århus"), item("2", "Łódź")))) shouldBe listOf("2", "1")
            names(sortItems(ListKind.PLAIN, listOf(item("1", "db"), item("2", "đa")))) shouldBe listOf("2", "1")
            names(sortItems(ListKind.PLAIN, listOf(item("1", "sz"), item("2", "ß")))) shouldBe listOf("2", "1")
            names(sortItems(ListKind.PLAIN, listOf(item("1", "of"), item("2", "œ")))) shouldBe listOf("2", "1")
            names(sortItems(ListKind.PLAIN, listOf(item("1", "tz"), item("2", "þ")))) shouldBe listOf("2", "1")
            names(sortItems(ListKind.PLAIN, listOf(item("1", "hz"), item("2", "ħ")))) shouldBe listOf("2", "1")
        }

        // R1-01: pins the order on a larger list (2,000 items, the list cap), shuffled with a fixed seed.
        test("plain: a shuffled 2,000-item list comes back in the expected order") {
            val alphabet = ('a'..'z').map { it.toString() } + listOf("æ", "ø", "å")
            val expected =
                alphabet
                    .flatMap { a -> alphabet.map { b -> a + b } }
                    .take(2000)
                    .mapIndexed { i, n -> item("id" + i.toString().padStart(4, '0'), n, created = i.toLong()) }
            val shuffled = expected.shuffled(kotlin.random.Random(42))
            names(sortItems(ListKind.PLAIN, shuffled)) shouldBe names(expected)
            names(sortItems(ListKind.PLAIN, shuffled.map { it.copy(name = it.name.uppercase()) })) shouldBe
                names(expected)
        }

        test("collection: release year, none last, then name") {
            val items =
                listOf(
                    item("1", "A"),
                    item("2", "C", year = 1990),
                    item("3", "B", year = 1990),
                    item("4", "Z", year = 1980),
                )
            names(sortItems(ListKind.COLLECTION, items)) shouldBe listOf("4", "3", "2", "1")
        }

        test("collection: re-release year never changes the order") {
            checkAll(itemsArb) { items ->
                val stripped = items.map { it.copy(reReleaseYear = null) }
                names(sortItems(ListKind.COLLECTION, items)) shouldBe names(sortItems(ListKind.COLLECTION, stripped))
            }
        }

        test("order is a permutation, independent of input order, and idempotent") {
            checkAll(itemsArb, Arb.element(ListKind.PLAIN, ListKind.COLLECTION)) { items, kind ->
                val sorted = sortItems(kind, items)
                sorted.sortedBy { it.id } shouldBe items.sortedBy { it.id }
                names(sortItems(kind, items.reversed())) shouldBe names(sorted)
                names(sortItems(kind, sorted)) shouldBe names(sorted)
            }
        }

        test("plain: case change of a name never changes the order") {
            checkAll(itemsArb) { items ->
                val upper = items.map { it.copy(name = it.name.uppercase()) }
                names(sortItems(ListKind.PLAIN, upper)) shouldBe names(sortItems(ListKind.PLAIN, items))
            }
        }

        test("each filter keeps exactly its items in order, and All keeps every one") {
            checkAll(itemsArb, Arb.element(ListKind.PLAIN, ListKind.COLLECTION)) { items, kind ->
                val sorted = sortItems(kind, items)
                val missing = filterItems(sorted, ItemFilter.MISSING)
                val had = filterItems(sorted, ItemFilter.HAVE)
                names(missing) shouldBe names(sorted.filter { !it.have })
                names(had) shouldBe names(sorted.filter { it.have })
                missing.size + had.size shouldBe sorted.size
                filterItems(sorted, ItemFilter.ALL) shouldBe sorted
            }
        }

        test("progress counts have of total") {
            progress(listOf(item("1", "a", have = true), item("2", "b"), item("3", "c", have = true))) shouldBe
                Progress(2, 3)
            progress(emptyList()) shouldBe Progress(0, 0)
        }

        test("progress of a list uses its stored counts") {
            progress(list("l", 0).copy(itemCount = 30, haveCount = 12)) shouldBe Progress(12, 30)
        }

        test("duplicate hint: same CatalogKey, case, spacing and unicode form") {
            val items = listOf(item("1", "Milk"), item("2", "Bær"))
            hasDuplicateName("  milk ", items) shouldBe true
            hasDuplicateName("BÆR", items) shouldBe true
            hasDuplicateName("bär", items) shouldBe false
            hasDuplicateName("Bread", items) shouldBe false
        }

        test("duplicate hint: blank name is never a duplicate, and the edited item is excluded") {
            val items = listOf(item("1", "Milk"), item("2", " "))
            hasDuplicateName("", items) shouldBe false
            hasDuplicateName("  ", items) shouldBe false
            hasDuplicateName("milk", items, ignoreId = "1") shouldBe false
        }

        test("overview: last opened first, never opened follow updatedAt, deleting hidden") {
            val lists = listOf(list("a", 100), list("b", 300), list("c", 200), list("d", 999, deleting = true))
            val opened = mapOf("a" to Instant.ofEpochSecond(500), "c" to Instant.ofEpochSecond(150))
            names2(overviewOrder(lists, opened)) shouldBe listOf("a", "b", "c")
        }

        test("overview: ties by id and independent of input order") {
            checkAll(Arb.list(Arb.int(0..3), 0..8), Arb.list(Arb.int(0..3).orNull(0.5), 0..8)) { ups, ops ->
                val lists = ups.mapIndexed { i, u -> list("l$i", u.toLong()) }
                val opened =
                    ops
                        .take(lists.size)
                        .mapIndexedNotNull { i, o ->
                            o?.let {
                                "l$i" to
                                    Instant.ofEpochSecond(it.toLong())
                            }
                        }.toMap()
                val sorted = overviewOrder(lists, opened)
                names2(overviewOrder(lists.reversed(), opened)) shouldBe names2(sorted)
                sorted.size shouldBe lists.size
            }
        }
    })

private fun names2(lists: List<TallyList>) = lists.map { it.id }
