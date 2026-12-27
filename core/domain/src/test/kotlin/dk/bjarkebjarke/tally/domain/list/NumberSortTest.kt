package dk.bjarkebjarke.tally.domain.list

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.ints.shouldBeLessThan
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.map
import io.kotest.property.checkAll
import java.math.BigInteger
import java.time.Instant

// trace: M2-361 ITEM-05.1 ITEM-05.2 LIST-01.7

private fun item(
    id: String,
    name: String,
    year: Int? = null,
    created: Long = 0,
) = ListItem(id, name, false, year, null, "u", Instant.ofEpochSecond(created), Instant.EPOCH, "u")

private fun list(
    id: String,
    name: String,
) = TallyList(id, ListKind.PLAIN, name, "me", null, Instant.EPOCH, Instant.EPOCH, 0, 0, false)

private fun sorted(vararg names: String) =
    sortItems(ListKind.PLAIN, names.mapIndexed { i, n -> item("i$i", n) }).map { it.name }

/** How two names compare when nothing but the name can decide: -1, 0 or 1. */
private fun compareNames(
    a: String,
    b: String,
): Int {
    fun firstOf(
        x: String,
        y: String,
    ) = sortItems(ListKind.PLAIN, listOf(item("1", x, created = 1), item("2", y, created = 0))).first().id
    // The second item is older, so it comes first on a tie: the first stays first only when its name is smaller.
    return when {
        firstOf(a, b) == "1" -> -1
        firstOf(b, a) == "1" -> 1
        else -> 0
    }
}

private fun strings(
    parts: List<String>,
    max: Int,
): Arb<String> = Arb.list(Arb.element(parts), 0..max).map { "n" + it.joinToString("") }

private val numberedNames = strings(listOf("0", "1", "2", "9", "a", "æ", " ", "-"), 5)

private val digits: Arb<String> =
    Arb.list(Arb.int(0..9), 1..40).map { it.joinToString("") }

class NumberSortTest :
    FunSpec({
        test("Bind 2 comes before Bind 10") {
            sorted("Bind 10", "Bind 2", "Bind 1") shouldBe listOf("Bind 1", "Bind 2", "Bind 10")
        }

        test("leading zeros do not count, so 02 and 2 tie: oldest first, then id") {
            val items =
                listOf(
                    item("b", "Vol 02", created = 1),
                    item("c", "Vol 2", created = 2),
                    item("a", "Vol 002", created = 2),
                )
            sortItems(ListKind.PLAIN, items).map { it.id } shouldBe listOf("b", "a", "c")
            sorted("x00", "x0") shouldBe listOf("x00", "x0")
        }

        test("a number stands where its digits stood: after the end and punctuation, before letters") {
            sorted("a b", "a10", "a2", "a-b", "a") shouldBe listOf("a", "a b", "a-b", "a2", "a10")
            sorted("aa", "a1", "aæ") shouldBe listOf("a1", "aa", "aæ")
        }

        test("every number of a name counts, in turn") {
            sorted("S2 E10", "S10 E1", "S2 E9") shouldBe listOf("S2 E9", "S2 E10", "S10 E1")
        }

        test("property: numbers of any length compare by value, never through an Int") {
            checkAll(digits, digits, Arb.element("", " b", "å")) { a, b, tail ->
                compareNames("Bind $a$tail", "Bind $b$tail") shouldBe
                    BigInteger(a).compareTo(BigInteger(b)).coerceIn(-1, 1)
            }
            checkAll(digits, Arb.int(1..5)) { a, zeros ->
                compareNames("Bind $a b", "Bind ${"0".repeat(zeros)}$a b") shouldBe 0
            }
            compareNames("Bind 9999999999999999999", "Bind 10000000000000000000") shouldBeLessThan 0
            compareNames("Bind 4294967296", "Bind 1") shouldBeGreaterThan 0
        }

        test("property: the name order is a total order") {
            checkAll(numberedNames, numberedNames, numberedNames) { a, b, c ->
                compareNames(a, a) shouldBe 0
                compareNames(a, b) shouldBe -compareNames(b, a)
                if (compareNames(a, b) <= 0 && compareNames(b, c) <= 0) {
                    (compareNames(a, c) <= 0) shouldBe true
                }
            }
        }

        test("property: names without digits sort as before, by character with the Danish letters last") {
            // Already folded and in the old order, so the old order is the order of the positions in this oldOrder.
            val oldOrder = " -.abn{æøå"
            val characters = " -.ab{æøå".map { it.toString() }
            val plain = strings(characters, 5)
            checkAll(plain, plain) { a, b ->
                val left = a.trim().replace(Regex(" +"), " ")
                val right = b.trim().replace(Regex(" +"), " ")
                val old =
                    left
                        .zip(right)
                        .map { (x, y) -> oldOrder.indexOf(x).compareTo(oldOrder.indexOf(y)) }
                        .firstOrNull { it != 0 } ?: left.length.compareTo(right.length)
                compareNames(a, b) shouldBe old.coerceIn(-1, 1)
            }
        }

        test("a collection sorts by number within one release year, and the year still comes first") {
            val items =
                listOf(
                    item("1", "Bind 10", 1990),
                    item("2", "Bind 2", 1990),
                    item("3", "Bind 30", 1980),
                    item("4", "Bind 1"),
                )
            sortItems(ListKind.COLLECTION, items).map { it.id } shouldBe listOf("3", "2", "1", "4")
        }

        test("the Lists screen in Name order sorts numbers as numbers") {
            val lists = listOf(list("a", "Box 10"), list("b", "Box 2"), list("c", "Box 02"))
            overviewOrder(lists, emptyMap(), ListSort.NAME).map { it.id } shouldBe listOf("b", "c", "a")
        }

        test("the duplicate hint still tells 02 and 2 apart") {
            hasDuplicateName("Bind 02", listOf(item("1", "Bind 2"))) shouldBe false
        }
    })
