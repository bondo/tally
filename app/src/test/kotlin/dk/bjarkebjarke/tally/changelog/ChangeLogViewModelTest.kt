package dk.bjarkebjarke.tally.changelog

import dk.bjarkebjarke.tally.domain.connectivity.ConnectivityUpdates
import dk.bjarkebjarke.tally.domain.list.ChangeLog
import dk.bjarkebjarke.tally.domain.list.ChangeLogs
import dk.bjarkebjarke.tally.domain.list.LogEnd
import dk.bjarkebjarke.tally.domain.list.LogRow
import dk.bjarkebjarke.tally.domain.list.LoggedWhat
import dk.bjarkebjarke.tally.domain.list.OpenChangeLog
import dk.bjarkebjarke.tally.testing.FakeChangeLogs
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.time.ZoneId
import java.time.ZoneOffset

// trace: M3-24.5 LIST-08.6 LIST-08.9 LIST-08.10 LIST-08.12

/** M3-24.5: the view model of the log of changes on its port, with the fake of the port. */
@OptIn(ExperimentalCoroutinesApi::class)
class ChangeLogViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val world = FakeChangeLogs()
    private val me = world.member
    private val network = MutableSharedFlow<Boolean>(replay = 1).apply { tryEmit(true) }
    private var reads = 0

    private val counted =
        object : ChangeLogs {
            override fun open(
                listId: String,
                zone: ZoneId,
            ): OpenChangeLog {
                val log = world.logs(me).open(listId, zone)
                return object : OpenChangeLog by log {
                    override suspend fun open() = log.open().also { reads++ }
                }
            }
        }

    @Before
    fun mainDispatcher() = Dispatchers.setMain(dispatcher)

    @After
    fun resetDispatcher() = Dispatchers.resetMain()

    private fun test(body: suspend TestScope.() -> Unit) = runTest(dispatcher) { body() }

    private fun TestScope.opened(): ChangeLogViewModel {
        val model = ChangeLogViewModel(counted, ConnectivityUpdates { network })
        model.open("l1", ZoneOffset.UTC)
        runCurrent()
        return model
    }

    private suspend fun TestScope.online(online: Boolean) {
        world.online(me, online)
        network.emit(online)
        runCurrent()
    }

    private suspend fun ticks(count: Int) =
        repeat(count) { world.write(world.creator, LoggedWhat.Check(it % 2 == 0), "i$it") }

    private fun ChangeLogViewModel.shown() = uiState.value.shouldBeInstanceOf<ChangeLogUiState.Shown>()

    private fun ChangeLogViewModel.lines() = shown().text.rows.filterIsInstance<LogRow.Single>()

    @Test
    fun loadsThenShowsTheLines() =
        test {
            world.share()
            ticks(2)
            val model = ChangeLogViewModel(counted, ConnectivityUpdates { network })
            model.uiState.value shouldBe ChangeLogUiState.Loading
            model.open("l1", ZoneOffset.UTC)
            runCurrent()
            model.lines().size shouldBe 2
            model.shown().offline shouldBe false
            model.open("l1", ZoneOffset.UTC)
            runCurrent()
            reads shouldBe 1
        }

    @Test
    fun aLogWithoutChangesIsShownEmpty() =
        test {
            world.share()
            opened().shown().text.rows shouldBe emptyList()
        }

    @Test
    fun offlineWithNothingOnThePhoneLoadsByItselfWhenOnline() =
        test {
            world.share()
            ticks(1)
            world.online(me, false)
            network.emit(false)
            val model = opened()
            model.uiState.value shouldBe ChangeLogUiState.NotOnPhone(offline = true)
            online(true)
            model.lines().size shouldBe 1
        }

    @Test
    fun backOnlineReadsTheFirstPageOnceNotOncePerChangeOfTheNetwork() =
        test {
            world.share()
            ticks(1)
            val model = opened()
            online(false)
            model.shown().offline shouldBe true
            model.lines().size shouldBe 1
            reads shouldBe 1
            online(true)
            online(true)
            online(true)
            reads shouldBe 2
            model.shown().offline shouldBe false
        }

    @Test
    fun anUnsentLineGetsItsTimeWhenSentAndARefusedOneGoes() =
        test {
            world.share()
            val sent = world.unsent(me, LoggedWhat.Check(true), "Sent")
            val refused = world.unsent(me, LoggedWhat.Check(false), "Refused")
            val model = opened()
            model.lines().map { it.line.at } shouldBe listOf(null, null)
            sent.send()
            refused.refuse()
            runCurrent()
            val left = model.lines().single().line
            left.at shouldNotBe null
            reads shouldBe 1
        }

    @Test
    fun aFirstPageThatCannotBeReadIsTheFullErrorUntilRetryWorks() =
        test {
            world.share()
            ticks(1)
            world.failReads(world.creator, true)
            val model = opened()
            model.uiState.value shouldBe ChangeLogUiState.Failed(offline = false, retrying = false)
            model.retry()
            runCurrent()
            model.uiState.value shouldBe ChangeLogUiState.Failed(offline = false, retrying = true)
            advanceTimeBy(999)
            model.uiState.value shouldBe ChangeLogUiState.Failed(offline = false, retrying = true)
            advanceTimeBy(2)
            model.uiState.value shouldBe ChangeLogUiState.Failed(offline = false, retrying = false)
            world.failReads(world.creator, false)
            model.retry()
            runCurrent()
            model.lines().size shouldBe 1
        }

    @Test
    fun aFailedReadAfterBeingOfflineKeepsTheUnsentLinesUnderANotice() =
        test {
            world.share()
            ticks(1)
            val model = opened()
            online(false)
            world.unsent(me, LoggedWhat.Check(true), "Unsent")
            runCurrent()
            world.failReads(world.creator, true)
            // The fake sends what the phone holds when it is back, so the unsent one is made after that.
            online(true)
            world.unsent(me, LoggedWhat.Check(true), "Later")
            runCurrent()
            model.shown().unread shouldBe true
            model.lines().isNotEmpty() shouldBe true
            online(false)
            model.shown().unread shouldBe false
            model.shown().offline shouldBe true
            online(true)
            model.shown().unread shouldBe true
            world.failReads(world.creator, false)
            model.retry()
            advanceTimeBy(1_001)
            model.shown().unread shouldBe false
        }

    @Test
    fun aFailedReadOfAnEmptyLogIsNeverShownAsEmpty() =
        test {
            world.share()
            val model = opened()
            online(false)
            world.failReads(world.creator, true)
            online(true)
            model.uiState.value shouldBe ChangeLogUiState.Failed(offline = false, retrying = false)
        }

    @Test
    fun showOlderAddsAPage() =
        test {
            world.share()
            ticks(ChangeLog.PAGE + 1)
            val model = opened()
            model.lines().size shouldBe ChangeLog.PAGE
            model.showOlder()
            runCurrent()
            model.lines().size shouldBe ChangeLog.PAGE + 1
            (model.shown().text.end is LogEnd.More) shouldBe false
        }

    @Test
    fun showOlderOfflineOrFailedSaysSoAndKeepsTheLines() =
        test {
            world.share()
            ticks(ChangeLog.PAGE + 1)
            val model = opened()
            online(false)
            model.showOlder()
            runCurrent()
            model.shown().problem shouldBe OlderProblem.NeedsConnection
            model.problemShown()
            runCurrent()
            model.shown().problem shouldBe null
            online(true)
            world.failReads(world.creator, true)
            model.showOlder()
            runCurrent()
            model.shown().problem shouldBe OlderProblem.Unread
            model.shown().unread shouldBe false
            model.shown().loadingOlder shouldBe false
            model.lines().size shouldBe ChangeLog.PAGE
        }

    @Test
    fun aLostListClosesTheLog() =
        test {
            world.share()
            ticks(ChangeLog.PAGE + 1)
            val model = opened()
            world.leave()
            model.showOlder()
            runCurrent()
            model.uiState.value shouldBe ChangeLogUiState.ListLost
        }

    @Test
    fun aClosedLogIsReadAgainWhenOpened() =
        test {
            world.share()
            val model = opened()
            model.close()
            model.uiState.value shouldBe ChangeLogUiState.Loading
            ticks(1)
            model.open("l1", ZoneOffset.UTC)
            runCurrent()
            model.lines().size shouldBe 1
            reads shouldBe 2
        }
}
