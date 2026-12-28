package dk.bjarkebjarke.tally.data.list

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.Test

// trace: M3-12.1.1 LIST-04.1

/** M3-12.1.1: one pass of a list's delete at a time, and a sign-out leaves none waiting. */
@OptIn(ExperimentalCoroutinesApi::class)
class DeletePassesTest {
    private val scope = TestScope()
    private val passes = DeletePasses()
    private val told = mutableListOf<String>()

    /** What a pass that [start] began waits for, and its caller's job. */
    private class Started(
        val answer: CompletableDeferred<Unit>,
        val job: Job,
    )

    /** A pass [name] of [listId] that sends one page and waits for its answer, which no cancel stops. */
    private fun start(
        listId: String,
        name: String,
    ): Started {
        val answer = CompletableDeferred<Unit>()
        val job =
            scope.backgroundScope.launch {
                passes.alone(listId) {
                    told += "$name begins"
                    withContext(NonCancellable) { answer.await() }
                    told += "$name ends"
                }
            }
        scope.runCurrent()
        return Started(answer, job)
    }

    private fun told(action: () -> Unit): List<String> {
        told.clear()
        action()
        scope.runCurrent()
        return told.toList()
    }

    @Test
    fun passesOfOneListTakeTurnsAndOneOfAnotherListWaitsForNone() {
        val first = start("films", "first")
        val second = start("films", "second")
        val third = start("films", "third")
        start("books", "other")
        told shouldContainExactly listOf("first begins", "other begins")
        told { first.answer.complete(Unit) } shouldContainExactly listOf("first ends", "second begins")
        told { second.answer.complete(Unit) } shouldContainExactly listOf("second ends", "third begins")
        told { third.answer.complete(Unit) } shouldContainExactly listOf("third ends")
        told { start("films", "fourth") } shouldContainExactly listOf("fourth begins")
    }

    @Test
    fun aPassThatFailsGivesItsTurnAway() {
        val failing = start("films", "failing")
        start("films", "next")
        told { failing.answer.completeExceptionally(IllegalStateException()) } shouldContainExactly
            listOf("next begins")
    }

    @Test
    fun aCancelledPassHasItsTurnTillItsPageIsAnsweredAndOneCancelledWhileItWaitsNeverBegins() {
        val sending = start("films", "sending")
        val waiting = start("films", "waiting")
        start("films", "next")
        told {
            sending.job.cancel()
            waiting.job.cancel()
        }.shouldBeEmpty()
        told { sending.answer.complete(Unit) } shouldContainExactly listOf("sending ends", "next begins")
    }

    @Test
    fun aSignOutLetsWhoWaitsGoOnAndTheNextUsersPassDoesNotWait() {
        val unanswered = start("films", "unanswered")
        val waiting = start("films", "waiting")
        told { passes.clear() } shouldContainExactly listOf("waiting begins")
        told { waiting.answer.complete(Unit) } shouldContainExactly listOf("waiting ends")
        val next = start("films", "next")
        start("films", "last")
        // an answer after all does not end the turn of the pass that came since
        told { unanswered.answer.complete(Unit) } shouldContainExactly listOf("unanswered ends")
        told { next.answer.complete(Unit) } shouldContainExactly listOf("next ends", "last begins")
    }
}
