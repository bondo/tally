package dk.bjarkebjarke.tally.domain.session

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.longs.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull

private const val CHECK_MS = 500L
private val times = Arb.long(0L..10_000L)
private val failed = Result.failure<Int>(IllegalStateException("denied"))

/**
 * Connections numbered from 1; a cut ends the one held, as a clear does. A read of connection n answers after
 * `delays[n]` (never without one): [failed] when n is in [fails], else n.
 */
private class Session(
    val delays: Map<Int, Long>,
    val fails: Set<Int> = emptySet(),
) {
    var current = 1
    val reads = mutableListOf<Int>()

    val fetch: suspend () -> Result<Int> = {
        readAgainIfCut({ current }, { it == current }, CHECK_MS) { n ->
            reads += n
            delay(delays[n] ?: awaitCancellation())
            if (n in fails) failed else Result.success(n)
        }
    }

    fun cutAfter(
        scope: TestScope,
        ms: Long,
    ) = scope.backgroundScope.launch {
        delay(ms)
        current++
    }
}

/** #407: a read that a clear cuts (a get() on a terminated Firestore instance never answers) runs once more. */
@OptIn(ExperimentalCoroutinesApi::class)
class CutReadsTest :
    FunSpec({
        test("a read the clear cut answers from the session's new connection, at most one check after the cut") {
            checkAll(times) { cutAfterMs ->
                runTest {
                    val session = Session(mapOf(2 to 0L)).also { it.cutAfter(this, cutAfterMs) }
                    session.fetch() shouldBe Result.success(2)
                    session.reads shouldBe listOf(1, 2)
                    currentTime shouldBeLessThanOrEqual cutAfterMs + CHECK_MS
                }
            }
        }

        test("a read on the connection still held is waited for, however slow; its answer, a failure too, stands") {
            checkAll(times, Arb.boolean()) { slowMs, fails ->
                runTest {
                    val session = Session(mapOf(1 to slowMs), if (fails) setOf(1) else emptySet())
                    session.fetch() shouldBe if (fails) failed else Result.success(1)
                    session.reads shouldBe listOf(1)
                    currentTime shouldBe slowMs
                }
            }
        }

        test("after a cut a failure reads again, and a success answered before the check stands") {
            runTest {
                val failing = Session(mapOf(1 to 100L, 2 to 0L), fails = setOf(1)).also { it.cutAfter(this, 50) }
                failing.fetch() shouldBe Result.success(2)
                val answered = Session(mapOf(1 to 100L)).also { it.cutAfter(this, 50) }
                answered.fetch() shouldBe Result.success(1)
                answered.reads shouldBe listOf(1)
            }
        }

        test("once more only: a second cut leaves the end to the caller's time limit") {
            runTest {
                val session = Session(emptyMap()).also { it.cutAfter(this, 0) }
                session.cutAfter(this, CHECK_MS * 2)
                withTimeoutOrNull(CHECK_MS * 10) { session.fetch() } shouldBe null
                session.reads shouldBe listOf(1, 2)
            }
        }
    })
