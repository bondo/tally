package dk.bjarkebjarke.tally.domain.session

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.checkAll
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

// trace: M2-323 AUTH-03.1 AUTH-03.2

/** M2-323: the steps after a write (its answer, a check, a resend) that a sign-out waits for. */
@OptIn(ExperimentalCoroutinesApi::class)
class OpenFollowUpsTest :
    FunSpec({
        fun CoroutineScope.waitOn(open: OpenFollowUps): Job = launch { open.awaitNone() }

        test("with no step begun, or each one ended, the wait is over at once") {
            runTest {
                val open = OpenFollowUps()
                val before = waitOn(open)
                runCurrent()
                before.isCompleted shouldBe true
                open.end(open.begin())
                val after = waitOn(open)
                runCurrent()
                after.isCompleted shouldBe true
            }
        }

        test("a step begun before the one it follows ended keeps the wait going: a check, then its resend") {
            runTest {
                val open = OpenFollowUps()
                val check = open.begin()
                val wait = waitOn(open)
                runCurrent()
                val resend = open.begin()
                open.end(check)
                runCurrent()
                wait.isCompleted shouldBe false
                open.end(resend)
                runCurrent()
                wait.isCompleted shouldBe true
            }
        }

        test("a step ended twice ends no other") {
            runTest {
                val open = OpenFollowUps()
                val (first, second) = open.begin() to open.begin()
                repeat(2) { open.end(first) }
                val wait = waitOn(open)
                runCurrent()
                wait.isCompleted shouldBe false
                open.end(second)
                runCurrent()
                wait.isCompleted shouldBe true
            }
        }

        test("clear ends the wait, and a step from before it ends none begun after it") {
            runTest {
                val open = OpenFollowUps()
                val old = open.begin()
                val wait = waitOn(open)
                runCurrent()
                open.clear()
                runCurrent()
                wait.isCompleted shouldBe true
                open.begin()
                open.end(old)
                val next = waitOn(open)
                runCurrent()
                next.isCompleted shouldBe false
                next.cancel()
            }
        }

        test("the wait is over exactly when every step begun has ended, in any order") {
            // Each number: 0 begins a step, any other ends the open step it points at, if there is one.
            checkAll(Arb.list(Arb.int(0..5), 0..30)) { moves ->
                runTest {
                    val open = OpenFollowUps()
                    val begun = mutableListOf<Long>()
                    moves.forEach { move ->
                        if (move == 0) {
                            begun += open.begin()
                        } else if (begun.isNotEmpty()) {
                            open.end(begun.removeAt(move % begun.size))
                        }
                        val wait = waitOn(open)
                        runCurrent()
                        wait.isCompleted shouldBe begun.isEmpty()
                        wait.cancel()
                    }
                }
            }
        }
    })
