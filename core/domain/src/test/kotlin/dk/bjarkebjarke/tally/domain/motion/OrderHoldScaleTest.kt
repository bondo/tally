package dk.bjarkebjarke.tally.domain.motion

import dk.bjarkebjarke.tally.domain.motion.OrderHoldEvent.Arrived
import dk.bjarkebjarke.tally.domain.motion.OrderHoldEvent.MotionStarted
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.ints.shouldBeLessThanOrEqual
import io.kotest.property.Arb
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.checkAll

/** A key that counts how often it is compared, so the hold's work is measured without a clock. */
private class Counted(
    private val id: Int,
    private val comparisons: IntArray,
) {
    override fun equals(other: Any?): Boolean {
        comparisons[0]++
        return other is Counted && other.id == id
    }

    override fun hashCode(): Int = id
}

private val keys: Arb<List<Int>> = Arb.list(Arb.int(0..300), 0..200)

/** What the hold shows for [next] while it shows [shown], written the plain way. */
private fun expected(
    shown: List<Int>,
    next: List<Int>,
): List<Int> = shown.filter { it in next } + next.filter { it !in shown }

// trace: M2-129
class OrderHoldScaleTest :
    FunSpec({
        test("holding a long order compares each key a bounded number of times") {
            listOf(200, 2_000).forEach { size ->
                val comparisons = IntArray(1)

                fun rows(ids: IntProgression) = ids.map { Counted(it, comparisons) }
                val held = OrderHold<Counted>().next(Arrived(rows(0 until size))).next(MotionStarted)
                comparisons[0] = 0
                // other instances of the same keys, in reverse, one removed and one added: a tick's next snapshot
                held.next(Arrived(rows(size downTo 1)))
                comparisons[0] shouldBeLessThanOrEqual 4 * size
            }
        }

        test("long overlapping orders hold the same way as the plain definition") {
            checkAll(keys, keys) { first, second ->
                val shown = first.distinct()
                val next = second.distinct()
                val held = OrderHold<Int>().next(Arrived(shown)).next(MotionStarted).next(Arrived(next))
                held.shown shouldContainExactly expected(shown, next)
            }
        }
    })
