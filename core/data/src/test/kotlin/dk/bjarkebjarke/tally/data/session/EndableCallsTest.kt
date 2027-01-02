package dk.bjarkebjarke.tally.data.session

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit

// trace: M2-405.1

/** M2-405.1: what frees the library's transaction threads once an instance is terminated. */
@Timeout(20)
class EndableCallsTest {
    private val calls = EndableCalls<Any>()
    private val ended = Any()
    private val other = Any()
    private val threads = Executors.newCachedThreadPool()

    @AfterEach
    fun tearDown() {
        threads.shutdownNow()
    }

    /** A call of [owner] that waits for [answer]; returns once it does. */
    private fun waiting(
        owner: Any,
        answer: CountDownLatch,
    ): Future<String> {
        val began = CountDownLatch(1)
        val call =
            threads.submit(
                Callable {
                    calls.run(owner) {
                        began.countDown()
                        answer.await()
                        "answered"
                    }
                },
            )
        began.await()
        return call
    }

    private fun Future<String>.failure() = shouldThrow<ExecutionException> { get(5, TimeUnit.SECONDS) }.cause

    @Test
    fun everyCallOfTheEndedOwnerThatWaitsIsInterrupted() {
        val waiting = List(5) { waiting(ended, CountDownLatch(1)) }
        calls.end(ended)
        waiting.forEach { it.failure().shouldBeInstanceOf<InterruptedException>() }
    }

    @Test
    fun aCallOfAnotherOwnerGoesOn() {
        val answer = CountDownLatch(1)
        val waiting = waiting(other, answer)
        waiting(ended, CountDownLatch(1))
        calls.end(ended)
        answer.countDown()
        waiting.get(5, TimeUnit.SECONDS) shouldBe "answered"
        calls.run(other) { "new" } shouldBe "new"
    }

    @Test
    fun aCallOfAnEndedOwnerNeverBegins() {
        var began = false
        calls.end(ended)
        shouldThrow<IllegalStateException> { calls.run(ended) { began = true } }
        began shouldBe false
    }

    @Test
    fun aCallAnswersAndThrowsAsItsBodyDoes() {
        calls.run(ended) { 7 } shouldBe 7
        shouldThrow<ArithmeticException> { calls.run(ended) { throw ArithmeticException() } }
    }

    @Test
    fun aThreadWhoseCallIsOverIsNotInterrupted() {
        calls.run(ended) { }
        runCatching { calls.run(ended) { error("failed") } }
        calls.end(ended)
        Thread.interrupted() shouldBe false
    }

    @Test
    fun anInterruptionThatTheCallDidNotNoticeDoesNotReachTheThreadsNextWork() {
        calls.run(ended) {
            calls.end(ended)
            Thread.currentThread().isInterrupted shouldBe true
        }
        Thread.interrupted() shouldBe false
    }

    @Test
    fun anInterruptionBySomebodyElseIsKept() {
        calls.run(other) { Thread.currentThread().interrupt() }
        Thread.interrupted() shouldBe true
    }
}
