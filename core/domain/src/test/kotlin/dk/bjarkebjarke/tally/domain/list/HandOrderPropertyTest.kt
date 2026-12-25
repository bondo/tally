package dk.bjarkebjarke.tally.domain.list

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import kotlin.random.Random

// trace: M2-270.4 ITEM-08.4 ITEM-08.6 ITEM-08.7 ITEM-08.9 ITEM-08.10

private const val RUNS = 2_000

// Tied, adjacent, full-length and extreme places, so that gaps run out in most lists. Not the highest or lowest of all
// places: nothing fits beyond those, only a modified app writes them, and HandOrderTest covers them.
private val PLACES =
    listOf(
        "5",
        "5",
        "51",
        "5" + "0".repeat(48) + "1",
        "5" + "0".repeat(47) + "1",
        "G000V",
        "z".repeat(49) + "1",
        "1",
        "W",
    )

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

        test("with no tie or full gap a move writes the moved item and unconfirmed adds only") {
            checkAll(RUNS, Arb.long()) { seed ->
                val rnd = Random(seed)
                val items = (0 until rnd.nextInt(2, 9)).map { handItem("i$it", it.toLong()) }
                val start = items.map { it.id }.filter { rnd.nextInt(4) > 0 }.shuffled(rnd)
                val unconfirmed = items.map { it.id }.filter { it !in start && rnd.nextBoolean() }.toSet()
                val (id, anchor) = items.map { it.id }.shuffled(rnd)
                val move = HandOrder(start, emptyMap()).move(items, id, Drop.Above(anchor), unconfirmed)
                if (move != null) {
                    (move.places.keys - id - unconfirmed) shouldBe emptySet()
                    move.places.keys shouldContain id
                }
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
                val other = HandOrder(case.start, merged)
                other.sort(case.items.shuffled(rnd), case.unconfirmed).map { it.id } shouldBe case.ids(merged)
            }
        }
    })
