package dk.bjarkebjarke.tally.data.list

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.Test

// trace: M2-385 HH-05.3

/** M2-385: one pass per list, a new open ends the old one, and a sign-out ends them all. */
@OptIn(ExperimentalCoroutinesApi::class)
class FormerMemberPassesTest {
    private val scope = TestScope()
    private val passes = FormerMemberPasses(scope.backgroundScope)
    private val told = mutableListOf<String>()

    /** A pass [name] of [listId] that sends one page, then waits for [answer] before the next one. */
    private fun start(
        listId: String,
        name: String,
        answer: CompletableDeferred<Unit> = CompletableDeferred(),
    ): CompletableDeferred<Unit> {
        passes.start(listId) {
            told += "$name 1"
            answer.await()
            told += "$name 2"
        }
        scope.runCurrent()
        return answer
    }

    private fun answered(vararg answers: CompletableDeferred<Unit>) {
        told.clear()
        answers.forEach { it.complete(Unit) }
        scope.runCurrent()
    }

    @Test
    fun aNewOpenOfAListEndsItsOldPassAndNoOtherLists() {
        val (old, other) = start("films", "old") to start("books", "other")
        val new = start("films", "new")
        told shouldContainExactly listOf("old 1", "other 1", "new 1")
        answered(old, other, new)
        told shouldContainExactly listOf("other 2", "new 2")
    }

    @Test
    fun theNewPassStartsOnceTheOldOneHasEnded() {
        val page = CompletableDeferred<Unit>()
        passes.start("films") {
            withContext(NonCancellable) { page.await() } // what it does now, a cancel does not stop
            told += "old page"
        }
        scope.runCurrent()
        val new = start("films", "new")
        told.shouldBeEmpty()
        answered(page)
        told shouldContainExactly listOf("old page", "new 1")
        answered(new)
        told shouldContainExactly listOf("new 2")
    }

    @Test
    fun aPassIsEndedAlsoWhenTheOneAfterItNeverBegan() {
        val old = start("films", "old")
        passes.start("films") { told += "between" }
        val new = start("films", "new")
        answered(old, new)
        told shouldContainExactly listOf("new 2")
        val last = start("films", "last")
        passes.start("films") { told += "between" }
        passes.clear()
        answered(last)
        told.shouldBeEmpty()
    }

    @Test
    fun aPassThatEndedDoesNotTakeTheNextOneOfItsListWithIt() {
        answered(start("films", "old"))
        val new = start("films", "new")
        passes.clear()
        answered(new)
        told.shouldBeEmpty() // clear still knew the new one
    }

    @Test
    fun clearEndsEveryPassAndTheNextUsersStart() {
        val both = arrayOf(start("films", "one"), start("books", "two"))
        passes.clear()
        answered(*both)
        told.shouldBeEmpty()
        val next = start("films", "next")
        answered(next)
        told shouldContainExactly listOf("next 2")
    }
}
