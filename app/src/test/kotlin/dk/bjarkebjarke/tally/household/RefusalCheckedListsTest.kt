package dk.bjarkebjarke.tally.household

import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.Lists
import dk.bjarkebjarke.tally.domain.list.ListsOverview
import dk.bjarkebjarke.tally.testing.FakeHouseholdNotices
import dk.bjarkebjarke.tally.testing.FakeLists
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Test

// trace: M2-269.1 LIST-01.15

/** M2-269.1 (R3-03): a failed read of the household's lists asks for the membership check and says when it ended. */
@OptIn(ExperimentalCoroutinesApi::class)
class RefusalCheckedListsTest {
    private val reads = FakeLists("me", "h1")
    private val notices = FakeHouseholdNotices()
    private val application = CoroutineScope(UnconfinedTestDispatcher())
    private val lists = RefusalCheckedLists(reads, notices, application)
    private val seen = mutableListOf<ListsOverview?>()

    private fun collect() =
        CoroutineScope(UnconfinedTestDispatcher()).launch { lists.overview().collect { seen += it } }

    private val checking get() = seen.map { it?.checking }

    /** The household's read fails, and a check runs until the test completes the returned one. */
    private fun refused() =
        CompletableDeferred<Unit>().also {
            withAList()
            reads.householdUnreadable = true
            notices.check = it
        }

    private fun withAList() = runBlocking { reads.create(ListKind.PLAIN, "Mine") }

    @Test
    fun aFailedHouseholdReadIsCheckingUntilOneCheckEndsAlsoWhenTheOtherListsChange() {
        val check = refused()
        val job = collect()
        seen.last()!!.partial shouldBe true
        withAList()
        checking shouldBe listOf(true, true)
        check.complete(Unit)
        withAList()
        notices.rechecks shouldBe listOf(true)
        checking.drop(2) shouldBe listOf(false, false)
        seen.last()!!.partial shouldBe true
        job.cancel()
    }

    @Test
    fun aNewReadAnsweredFromTheCopyIsStillCheckingWhileTheCheckRuns() {
        val check = CompletableDeferred<Unit>().also { notices.check = it }
        var answer = ListsOverview(emptyList(), partial = true, householdFailed = true)
        val source =
            object : Lists by reads {
                override fun overview() = flow { emit(answer) }
            }
        val checked = RefusalCheckedLists(source, notices, application)
        CoroutineScope(UnconfinedTestDispatcher()).launch { checked.overview().collect {} }.cancel()
        answer = ListsOverview(emptyList(), partial = true)
        val job = CoroutineScope(UnconfinedTestDispatcher()).launch { checked.overview().collect { seen += it } }
        checking shouldBe listOf(true)
        check.complete(Unit)
        checking shouldBe listOf(true, false)
        notices.rechecks shouldBe listOf(true)
        job.cancel()
    }

    @Test
    fun theCheckOutlivesTheScreenAndEachNewReadThatFailsIsCheckedAgain() {
        val check = refused()
        collect().cancel()
        notices.checksEnded shouldBe 0
        check.complete(Unit)
        notices.checksEnded shouldBe 1
        collect().cancel()
        notices.rechecks shouldBe listOf(true, true)
    }

    @Test
    fun aFailedReadOfOwnListsOrNoFailureAsksForNothing() {
        withAList()
        runBlocking { lists.overview().first()!!.checking shouldBe false }
        reads.ownUnreadable = true
        runBlocking { lists.overview().first() shouldBe null }
        notices.rechecks shouldBe emptyList()
    }
}
