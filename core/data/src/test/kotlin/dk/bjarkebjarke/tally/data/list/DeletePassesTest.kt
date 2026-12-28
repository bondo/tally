package dk.bjarkebjarke.tally.data.list

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import org.junit.jupiter.api.Test
import java.io.IOException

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

    /** A pass [name] of [listId] that sends one page and waits for its answer. */
    private fun start(
        listId: String,
        name: String,
    ): Started {
        val answer = CompletableDeferred<Unit>()
        val job =
            scope.backgroundScope.launch {
                try {
                    passes.alone(listId) { turn ->
                        told += "$name begins"
                        turn.sent = answer
                        answer.await()
                        told += "$name ends"
                    }
                } catch (expected: IOException) {
                    told += "$name fails"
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
        told { failing.answer.completeExceptionally(IOException()) } shouldContainExactlyInAnyOrder
            listOf("failing fails", "next begins")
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
        told { sending.answer.complete(Unit) } shouldContainExactly listOf("next begins")
    }

    /** The flag of a pass that waited can be unanswered too. */
    @Test
    fun aSignOutLetsWhoWaitsGoOnAndNoneWaitsForAnotherFromThenOn() {
        start("films", "unanswered")
        start("films", "waiting")
        start("films", "last")
        told { passes.clear() } shouldContainExactly listOf("waiting begins", "last begins")
        told { start("films", "late") } shouldContainExactly listOf("late begins")
    }
}
