package dk.bjarkebjarke.tally.domain.list

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import java.time.Instant
import kotlin.random.Random

// trace: M2-270.4.1 ITEM-08.1 ITEM-08.6 ITEM-08.7 ITEM-08.9

internal fun handItem(
    id: String,
    created: Long = 0,
) = ListItem(id, id, false, null, null, "u", Instant.ofEpochSecond(1_800_000_000 + created), Instant.EPOCH, "u")

private val abc = listOf("a", "b", "c", "d").map { handItem(it) }

private fun HandOrder.ids(
    items: List<ListItem>,
    unconfirmed: Set<String> = emptySet(),
) = sort(items, unconfirmed).map { it.id }

private val started = HandOrder(listOf("a", "b", "c", "d"), emptyMap())

class HandOrderTest :
    FunSpec({
        test("items in start keep its order, whatever their names and times") {
            HandOrder(listOf("c", "a", "d", "b"), emptyMap()).ids(abc) shouldBe listOf("c", "a", "d", "b")
        }

        test("an item not in start is last, by createdAt and then id") {
            val items = abc + handItem("z", 1) + handItem("y", 2) + handItem("x", 2)
            started.ids(items) shouldBe listOf("a", "b", "c", "d", "z", "x", "y")
        }

        test("an unconfirmed add is last even when this phone's clock is behind") {
            val items = abc + handItem("old", 100) + handItem("new", -100)
            started.ids(items, setOf("new")) shouldBe listOf("a", "b", "c", "d", "old", "new")
        }

        test("a placed entry orders the item, ties go by createdAt and then id") {
            val items = listOf(handItem("a", 2), handItem("b", 1), handItem("c", 1))
            HandOrder(emptyList(), mapOf("a" to "5", "b" to "5", "c" to "5")).ids(items) shouldBe listOf("b", "c", "a")
        }

        test("a malformed entry and an unknown id in start or placed change nothing") {
            val bad = mapOf("d" to "", "c" to "10", "b" to "a b", "a" to "1".repeat(51), "gone" to "1")
            HandOrder(listOf("gone", "a", "b", "c", "d", "a"), bad).ids(abc) shouldBe listOf("a", "b", "c", "d")
        }

        test("a placed item keeps its place when it is renamed, checked, or removed and brought back") {
            val order = HandOrder(listOf("a", "b", "c", "d"), mapOf("d" to "1"))
            order.ids(abc) shouldBe listOf("d", "a", "b", "c")
            order.ids(abc.filter { it.id != "d" }) shouldBe listOf("a", "b", "c")
            order.ids(abc.map { if (it.id == "d") it.copy(name = "z", have = true) else it }) shouldBe
                listOf("d", "a", "b", "c")
        }

        test("two phones' places for two items both count, on any order of the items read") {
            val merged = HandOrder(listOf("a", "b", "c", "d"), mapOf("d" to "1", "a" to "z"))
            merged.ids(abc) shouldBe listOf("d", "b", "c", "a")
            merged.ids(abc.reversed()) shouldBe listOf("d", "b", "c", "a")
        }

        test("unconfirmed adds stay last after a place beyond their clock guess, in the order of their guesses") {
            val items = abc + handItem("n", 10) + handItem("m", 11)
            val order = HandOrder(listOf("a", "b", "c", "d"), mapOf("a" to "y"))
            order.ids(items, setOf("n", "m")) shouldBe listOf("b", "c", "d", "a", "n", "m")
            order.ids(items) shouldBe listOf("b", "c", "d", "n", "m", "a")
        }

        test("any start, places and unconfirmed adds give every item once, in one order however the items are read") {
            checkAll(500, Arb.long()) { seed ->
                val rnd = Random(seed)
                val items = (0 until rnd.nextInt(0, 9)).map { handItem("i$it", rnd.nextLong(-3, 3)) }
                val ids = items.map { it.id }
                val start = ids.filter { rnd.nextBoolean() }.shuffled(rnd)
                val placed = ids.filter { rnd.nextBoolean() }.associateWith { listOf("", "5", "z", "W1").random(rnd) }
                val unconfirmed = ids.filter { rnd.nextBoolean() }.toSet()
                val order = HandOrder(start, placed)
                val shown = order.ids(items, unconfirmed)
                shown.sorted() shouldBe ids.sorted()
                order.ids(items.shuffled(rnd), unconfirmed) shouldBe shown
                // An add without a place of its own is after everything that has one.
                val open = unconfirmed.filter { it !in start && placed[it].orEmpty().isEmpty() }.toSet()
                shown.takeLast(open.size).toSet() shouldBe open
            }
        }
    })
