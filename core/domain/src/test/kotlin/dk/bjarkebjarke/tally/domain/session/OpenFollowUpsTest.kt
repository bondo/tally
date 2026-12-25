package dk.bjarkebjarke.tally.domain.session

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.checkAll
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

// trace: M2-323 AUTH-03.1 AUTH-03.2

/** Whether a wait on [open] started now is over at once. */
@OptIn(ExperimentalCoroutinesApi::class)
private fun TestScope.over(open: OpenFollowUps): Boolean {
    val wait = launch { open.awaitNone() }
    runCurrent()
    return wait.isCompleted.also { wait.cancel() }
}

/** M2-323: the steps after a write (its answer, a check, a resend) that a sign-out waits for. */
@OptIn(ExperimentalCoroutinesApi::class)
class OpenFollowUpsTest :
    FunSpec({
        test("a step begun before the one it follows ended keeps the wait going: a check, then its resend") {
            runTest {
                val open = OpenFollowUps()
                val check = open.begin()
                val wait = launch { open.awaitNone() }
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
                over(open) shouldBe false
                open.end(second)
                over(open) shouldBe true
            }
        }

        test("clear ends the wait, and a step from before it ends none begun after it") {
            runTest {
                val open = OpenFollowUps()
                val old = open.begin()
                open.clear()
                over(open) shouldBe true
                open.begin()
                open.end(old)
                over(open) shouldBe false
            }
        }

        test("the wait is over exactly when every step begun has ended, in any order") {
            // Each number: 0 begins a step, any other ends the open step it points at, if there is one.
            checkAll(Arb.list(Arb.int(0..5), 0..30)) { moves ->
                runTest {
                    val open = OpenFollowUps()
                    val begun = mutableListOf<Long>()
                    over(open) shouldBe true
                    moves.forEach { move ->
                        if (move == 0) {
                            begun += open.begin()
                        } else if (begun.isNotEmpty()) {
                            open.end(begun.removeAt(move % begun.size))
                        }
                        over(open) shouldBe begun.isEmpty()
                    }
                }
            }
        }
    })
