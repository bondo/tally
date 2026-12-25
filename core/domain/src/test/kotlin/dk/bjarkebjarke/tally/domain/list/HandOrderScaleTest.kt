package dk.bjarkebjarke.tally.domain.list

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.ints.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import kotlin.random.Random

// trace: M2-270.4 ITEM-08.4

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

// The named cases of K4, on 2,000 items. A spec of its own, so that PIT tries the fast specs first.
class HandOrderScaleTest :
    FunSpec({
        test("2,000 moves to the top, and to the bottom, write one short place each") {
            listOf(true, false).forEach { top ->
                val run = Run(2_000)
                val rnd = Random(1)
                val order = run.order().toMutableList()
                repeat(2_000) {
                    val id = order[rnd.nextInt(order.size)]
                    run.move(id, if (top) Drop.Above(order.first()) else Drop.Below(order.last()))
                    order.remove(id)
                    order.add(if (top) 0 else order.size, id)
                }
                run.order() shouldBe order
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
            // K4: the second place is first needed at move 260.
            run.sizes.indexOfFirst { it > 1 } shouldBe 259
            run.sizes.max() shouldBe 2
        }

        test("turns from both sides into one spot run out of room and go on") {
            val run = Run(2_000)
            val order = run.order()
            var above = order[999]
            var below = order[1000]
            repeat(300) { turn ->
                val id = order[if (turn % 2 == 0) turn / 2 else 1999 - turn / 2]
                run.move(id, Drop.Below(above))
                if (turn % 2 == 0) above = id else below = id
                val now = run.order()
                now.indexOf(below) shouldBe now.indexOf(above) + 1
            }
            // K4: the gap runs out at move 277.
            run.sizes.indexOfFirst { it > 1 } shouldBe 276
            run.sizes.max() shouldBe 15
        }
    })
