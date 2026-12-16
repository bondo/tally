package dk.bjarkebjarke.tally.domain.motion

import dk.bjarkebjarke.tally.domain.motion.OrderHoldEvent.Arrived
import dk.bjarkebjarke.tally.domain.motion.OrderHoldEvent.MotionSettled
import dk.bjarkebjarke.tally.domain.motion.OrderHoldEvent.MotionStarted
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.choice
import io.kotest.property.arbitrary.constant
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.map
import io.kotest.property.checkAll

private val orders: Arb<List<Int>> =
    Arb.list(Arb.int(0..6), 0..6).map {
        it.distinct().shuffled(kotlin.random.Random(it.sum()))
    }
private val events: Arb<OrderHoldEvent<Int>> =
    Arb.choice(orders.map { Arrived(it) }, Arb.constant(MotionStarted), Arb.constant(MotionSettled))
private val runs: Arb<List<OrderHoldEvent<Int>>> = Arb.list(events, 0..14)

private fun fold(sequence: List<OrderHoldEvent<Int>>): List<OrderHold<Int>> =
    sequence.runningFold(OrderHold<Int>()) { state, event -> state.next(event) }

// trace: M2-94.2 (bug #956)
class OrderHoldTest :
    FunSpec({
        test("while a motion runs, the keys already shown keep their order") {
            checkAll(runs) { sequence ->
                fold(sequence).zipWithNext().forEach { (before, after) ->
                    if (before.moving && after.moving) {
                        after.shown.filter { it in before.shown } shouldContainExactly
                            before.shown.filter { it in after.shown }
                    }
                }
            }
        }

        test("the shown keys are always the keys of the latest arrival") {
            checkAll(runs) { sequence ->
                fold(sequence).forEach { it.shown shouldContainExactlyInAnyOrder it.latest }
            }
        }

        test("a new key goes last while a motion runs, and a removed key leaves at once") {
            val running = OrderHold<Int>().next(Arrived(listOf(1, 2, 3))).next(MotionStarted)
            running.next(Arrived(listOf(9, 3, 1, 4))).shown shouldContainExactly listOf(1, 3, 9, 4)
        }

        test("after a settle the shown order is the latest arrival") {
            checkAll(runs) { sequence ->
                val last = fold(sequence + MotionSettled).last()
                last.shown shouldBe last.latest
            }
        }

        test("with no motion the latest order shows at once") {
            checkAll(runs) { sequence ->
                fold(sequence).filter { !it.moving }.forEach { it.shown shouldBe it.latest }
            }
        }

        test("a settle with nothing pending changes nothing") {
            val state = OrderHold<Int>().next(Arrived(listOf(2, 1)))
            state.next(MotionSettled) shouldBe state
        }

        test("a second start before a settle keeps holding until one settle") {
            val state =
                OrderHold<Int>()
                    .next(Arrived(listOf(1, 2)))
                    .next(MotionStarted)
                    .next(MotionStarted)
                    .next(Arrived(listOf(2, 1)))
            state.shown shouldContainExactly listOf(1, 2)
            state.next(MotionSettled).shown shouldContainExactly listOf(2, 1)
        }
    })
