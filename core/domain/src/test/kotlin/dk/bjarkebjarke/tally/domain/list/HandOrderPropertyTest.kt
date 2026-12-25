package dk.bjarkebjarke.tally.domain.list

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.ints.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import kotlin.random.Random

// trace: M2-270.4 ITEM-08.4 ITEM-08.6 ITEM-08.7 ITEM-08.9 ITEM-08.10

private const val RUNS = 2_000

// Tied, adjacent, full-length and extreme places, so that gaps run out in most lists.
private val PLACES =
    listOf("5", "5", "51", "5" + "0".repeat(48) + "1", "5" + "0".repeat(47) + "1", "G000V", "z".repeat(50), "1", "W")

/** A list with any start, places, ties and unconfirmed adds. */
private class Case(
    rnd: Random,
) {
    val items = (0 until rnd.nextInt(2, 9)).map { handItem("i$it", rnd.nextLong(-3, 3)) }
    val start = items.map { it.id }.filter { rnd.nextBoolean() }.shuffled(rnd)
    val placed = items.filter { rnd.nextInt(3) == 0 }.associate { it.id to PLACES.random(rnd) }
    val unconfirmed = items.map { it.id }.filter { rnd.nextInt(4) == 0 }.toSet()

    fun ids(entries: Map<String, String> = placed) = HandOrder(start, entries).sort(items, unconfirmed).map { it.id }

    fun move(rnd: Random): Pair<String, Drop> {
        val (id, anchor) = items.map { it.id }.shuffled(rnd)
        return id to if (rnd.nextBoolean()) Drop.Above(anchor) else Drop.Below(anchor)
    }
}

private fun moved(
    order: List<String>,
    id: String,
    drop: Drop,
): List<String> {
    val others = order - id
    val at = others.indexOf(drop.anchor) + if (drop is Drop.Below) 1 else 0
    return others.take(at) + id + others.drop(at)
}

/** A long run of moves on [count] items, keeping what K4 says about them. */
private class Run(
    count: Int,
) {
    private val items = (0 until count).map { handItem("i" + "$it".padStart(4, '0')) }
    private val start = items.map { it.id }
    private var placed = emptyMap<String, String>()
    var longest = 0
    val sizes = mutableListOf<Int>()

    fun order() = HandOrder(start, placed).sort(items).map { it.id }

    fun move(
        id: String,
        drop: Drop,
    ) {
        val move = HandOrder(start, placed).move(items, id, drop) ?: return
        placed = applied(placed, move)
        sizes += move.places.size
        longest = maxOf(longest, move.places.values.maxOf { it.length })
    }
}

class HandOrderPropertyTest :
    FunSpec({
        test("a move gives the shown order with one item moved, valid places, and Undo gives the order back") {
            var several = 0
            checkAll(RUNS, Arb.long()) { seed ->
                val rnd = Random(seed)
                val case = Case(rnd)
                val before = case.ids()
                val (id, drop) = case.move(rnd)
                val move = HandOrder(case.start, case.placed).move(case.items, id, drop, case.unconfirmed)
                val expected = moved(before, id, drop)
                if (move == null) {
                    expected shouldBe before
                } else {
                    move.places.values
                        .all { PLACE.matches(it) }
                        .shouldBeTrue()
                    val after = applied(case.placed, move)
                    case.ids(after) shouldBe expected
                    val old = move.before
                    case.ids(if (old == null) after - id else after + (id to old)) shouldBe before
                    if (move.places.size > 1) several++
                }
            }
            several shouldBeGreaterThan 0
        }

        test("one place is written when no two places are tied or full and every add is confirmed") {
            checkAll(RUNS, Arb.long()) { seed ->
                val rnd = Random(seed)
                val items = (0 until rnd.nextInt(2, 9)).map { handItem("i$it", it.toLong()) }
                val order = HandOrder(items.map { it.id }.shuffled(rnd), emptyMap())
                val (id, anchor) = items.map { it.id }.shuffled(rnd)
                val move = order.move(items, id, Drop.Above(anchor))
                (move?.places?.size ?: 1) shouldBe 1
            }
        }

        test("two phones' moves merged by item give one order, and items nobody wrote keep theirs") {
            checkAll(RUNS, Arb.long()) { seed ->
                val rnd = Random(seed)
                val case = Case(rnd)
                val order = HandOrder(case.start, case.placed)
                val (one, two) =
                    List(2) {
                        val (id, drop) = case.move(rnd)
                        order.move(case.items, id, drop, case.unconfirmed)?.places.orEmpty()
                    }
                val merged = case.placed + one + two
                val written = one.keys + two.keys
                case.ids(merged) - written shouldBe case.ids() - written
                case.ids(merged) shouldBe case.ids(case.placed + one + merged.filterKeys { it in two })
            }
        }

        // The named cases of K4, on 2,000 items.
        test("2,000 moves to the top, and to the bottom, write one short place each") {
            listOf<(List<String>) -> Drop>({ Drop.Above(it.first()) }, { Drop.Below(it.last()) }).forEach { end ->
                val run = Run(2_000)
                val rnd = Random(1)
                repeat(2_000) {
                    val order = run.order()
                    run.move(order.random(rnd), end(order))
                }
                run.sizes.max() shouldBe 1
                run.longest shouldBeLessThanOrEqual 8
            }
        }

        test("2,000 items sorted by hand from the top down need at most two places a move") {
            val run = Run(2_000)
            val wanted = run.order().shuffled(Random(1))
            run.move(wanted[0], Drop.Above(run.order().first()))
            wanted.zipWithNext().forEach { (above, id) -> run.move(id, Drop.Below(above)) }
            run.order() shouldBe wanted
            run.sizes.max() shouldBe 2
        }

        test("turns from both sides into one spot run out of room and go on") {
            val run = Run(2_000)
            val order = run.order()
            var above = order[999]
            var below = order[1000]
            repeat(600) { turn ->
                val id = order[if (turn % 2 == 0) turn / 2 else 1999 - turn / 2]
                run.move(id, Drop.Below(above))
                if (turn % 2 == 0) above = id else below = id
                val now = run.order()
                now.indexOf(below) shouldBe now.indexOf(above) + 1
            }
            run.sizes.indexOfFirst { it > 1 } shouldBeGreaterThan 200
            run.sizes.max() shouldBeLessThanOrEqual 600
        }
    })
