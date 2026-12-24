package dk.bjarkebjarke.tally.household

import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListsOverview
import dk.bjarkebjarke.tally.testing.FakeHouseholdNotices
import dk.bjarkebjarke.tally.testing.FakeLists
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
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

    private fun withAList() = runBlocking { reads.create(ListKind.PLAIN, "Mine") }

    @Test
    fun aFailedHouseholdReadIsCheckingUntilTheCheckEnds() {
        withAList()
        reads.householdUnreadable = true
        val check = CompletableDeferred<Unit>().also { notices.check = it }
        val job = collect()
        notices.rechecks shouldBe listOf(true)
        checking shouldBe listOf(true)
        seen.last()!!.partial shouldBe true
        check.complete(Unit)
        checking shouldBe listOf(true, false)
        seen.last()!!.partial shouldBe true
        job.cancel()
    }

    @Test
    fun aChangeOfTheOtherListsAsksForNoSecondCheck() {
        withAList()
        reads.householdUnreadable = true
        val check = CompletableDeferred<Unit>().also { notices.check = it }
        val job = collect()
        withAList()
        checking shouldBe listOf(true, true)
        check.complete(Unit)
        withAList()
        notices.rechecks shouldBe listOf(true)
        seen.last()!!.checking shouldBe false
        seen.last()!!.lists.size shouldBe 3
        job.cancel()
    }

    @Test
    fun eachNewReadThatFailsIsCheckedAgain() {
        withAList()
        reads.householdUnreadable = true
        collect().cancel()
        collect().cancel()
        notices.rechecks shouldBe listOf(true, true)
    }

    @Test
    fun theCheckOutlivesTheScreenThatStartedIt() {
        withAList()
        reads.householdUnreadable = true
        val check = CompletableDeferred<Unit>().also { notices.check = it }
        collect().cancel()
        notices.checksEnded shouldBe 0
        check.complete(Unit)
        notices.checksEnded shouldBe 1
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
