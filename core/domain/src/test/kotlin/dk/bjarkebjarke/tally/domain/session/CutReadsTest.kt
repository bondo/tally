package dk.bjarkebjarke.tally.domain.session

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.longs.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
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

/**
 * A session's connections, numbered from 1; [cut] ends the one it holds, as a clear does, so the next read goes to
 * a new one. [read] answers each connection after its [delays] entry (never without one) with [answers]' entry, or
 * with the connection's number.
 */
private class Session {
    var current = 1
    val reads = mutableListOf<Int>()
    val delays = mutableMapOf<Int, Long>()
    val answers = mutableMapOf<Int, Result<Int>>()

    fun cut() {
        current++
    }

    val read: suspend (Int) -> Result<Int> = { connection ->
        reads += connection
        delay(delays[connection] ?: awaitCancellation())
        answers[connection] ?: Result.success(connection)
    }

    val fetch: suspend () -> Result<Int> = { readAgainIfCut({ current }, { it == current }, CHECK_MS, read) }

    /** Ends the connection [ms] after now, in [scope]'s background. */
    fun cutAfter(
        scope: TestScope,
        ms: Long,
    ) {
        scope.backgroundScope.launch {
            delay(ms)
            cut()
        }
    }
}

/** #407: a read that a clear cuts (a get() on a terminated Firestore instance never answers) runs once more. */
@OptIn(ExperimentalCoroutinesApi::class)
class CutReadsTest :
    FunSpec({
        test("a read the clear cut answers from the session's new connection, at most one check after the cut") {
            checkAll(times) { cutAfterMs ->
                runTest {
                    val session = Session().apply { delays[2] = 0 }
                    session.cutAfter(this, cutAfterMs)
                    session.fetch() shouldBe Result.success(2)
                    session.reads shouldBe listOf(1, 2)
                    currentTime shouldBeLessThanOrEqual cutAfterMs + CHECK_MS
                }
            }
        }

        test("a slow read on the connection the session still holds is waited for and read once") {
            checkAll(times) { slowMs ->
                runTest {
                    val session = Session().apply { delays[1] = slowMs }
                    session.fetch() shouldBe Result.success(1)
                    session.reads shouldBe listOf(1)
                    currentTime shouldBe slowMs
                }
            }
        }

        test("a failure on the connection the session still holds is the answer, with no second read") {
            runTest {
                val failed = Result.failure<Int>(IllegalStateException("denied"))
                val session = Session().apply { delays[1] = 100 }.apply { answers[1] = failed }
                session.fetch() shouldBe failed
                session.reads shouldBe listOf(1)
            }
        }

        test("a failure on a connection the clear has cut reads again; a success before the check is the answer") {
            runTest {
                val session = Session().apply { delays.putAll(mapOf(1 to 100L, 2 to 0L)) }
                session.answers[1] = Result.failure(IllegalStateException("terminated"))
                session.cutAfter(this, 50)
                session.fetch() shouldBe Result.success(2)
                val answered = Session().apply { delays[1] = 100 }
                answered.cutAfter(this, 50)
                answered.fetch() shouldBe Result.success(1)
                answered.reads shouldBe listOf(1)
            }
        }

        test("once more only: a second cut leaves the end to the caller's time limit") {
            runTest {
                val session = Session()
                session.cutAfter(this, 0)
                session.cutAfter(this, CHECK_MS * 2)
                withTimeoutOrNull(CHECK_MS * 10) { session.fetch() } shouldBe null
                session.reads shouldBe listOf(1, 2)
            }
        }
    })
