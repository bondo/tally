package dk.bjarkebjarke.tally.changelog

import dk.bjarkebjarke.tally.domain.connectivity.ConnectivityUpdates
import dk.bjarkebjarke.tally.domain.list.ChangeLog
import dk.bjarkebjarke.tally.domain.list.ChangeLogs
import dk.bjarkebjarke.tally.domain.list.LineWhat
import dk.bjarkebjarke.tally.domain.list.LogAnswer
import dk.bjarkebjarke.tally.domain.list.LogEnd
import dk.bjarkebjarke.tally.domain.list.LogRow
import dk.bjarkebjarke.tally.domain.list.LoggedWhat
import dk.bjarkebjarke.tally.domain.list.OpenChangeLog
import dk.bjarkebjarke.tally.testing.FakeChangeLogs
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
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
    private var olders = 0

    /** The collectors of the log's lines: what holds its listeners. */
    private var following = 0
    private val opens = mutableListOf<String>()

    /** While true, "Show older" reads and adds no line, as a page with only moves does (H20). */
    private var olderAddsNothing = false

    /** While set, a read of the first page or of an older one waits for it. */
    private var gate: CompletableDeferred<Unit>? = null

    private val counted =
        object : ChangeLogs {
            override fun open(
                listId: String,
                zone: ZoneId,
            ): OpenChangeLog {
                opens += listId
                val log = world.logs(me).open(listId, zone)
                return object : OpenChangeLog by log {
                    override val lines = log.lines.onStart { following++ }.onCompletion { following-- }

                    override suspend fun open(): LogAnswer {
                        reads++
                        gate?.await()
                        return log.open()
                    }

                    override suspend fun older(): LogAnswer {
                        olders++
                        gate?.await()
                        return if (olderAddsNothing) LogAnswer.Read else log.older()
                    }
                }
            }
        }

    @Before
    fun mainDispatcher() = Dispatchers.setMain(dispatcher)

    @After
    fun resetDispatcher() = Dispatchers.resetMain()

    /** A shared list with [lines] changes of the other member. */
    private fun test(
        lines: Int = 1,
        body: suspend TestScope.() -> Unit,
    ) = runTest(dispatcher) {
        world.share()
        repeat(lines) { world.write(world.creator, LoggedWhat.Check(it % 2 == 0), "i$it") }
        body()
    }

    /** As the screen collects the state. */
    private fun TestScope.screen(model: ChangeLogViewModel) = backgroundScope.launch { model.uiState.collect {} }

    private fun TestScope.opened(): ChangeLogViewModel {
        val model = ChangeLogViewModel(counted, ConnectivityUpdates { network })
        screen(model)
        model.open("l1", ZoneOffset.UTC)
        runCurrent()
        return model
    }

    private suspend fun TestScope.online(online: Boolean) {
        world.online(me, online)
        network.emit(online)
        runCurrent()
    }

    private fun ChangeLogViewModel.shown() = uiState.value.shouldBeInstanceOf<ChangeLogUiState.Shown>()

    private fun ChangeLogViewModel.lines() = shown().text.rows.filterIsInstance<LogRow.Single>()

    @Test
    fun loadsThenShowsTheLines() =
        test(lines = 2) {
            val model = opened()
            model.lines().size shouldBe 2
            model.shown().offline shouldBe false
            model.open("l1", ZoneOffset.UTC)
            runCurrent()
            reads shouldBe 1
            model.close()
            model.uiState.value shouldBe ChangeLogUiState.Loading
            model.open("l1", ZoneOffset.UTC)
            runCurrent()
            reads shouldBe 2
        }

    @Test
    fun theLogStopsFollowingTheNetworkFiveSecondsAfterItsScreenIsGone() =
        test {
            val model = ChangeLogViewModel(counted, ConnectivityUpdates { network })
            val shown = screen(model)
            model.open("l1", ZoneOffset.UTC)
            runCurrent()
            shown.cancel()
            advanceTimeBy(5_001)
            network.subscriptionCount.value shouldBe 0
            following shouldBe 0
            online(false)
            online(true)
            reads shouldBe 1
            screen(model)
            runCurrent()
            network.subscriptionCount.value shouldBe 1
            following shouldBe 1
            model.lines().size shouldBe 1
        }

    @Test
    fun aFirstReadThatEndsOfflineWhileTheScreenIsGoneIsMadeAgain() =
        test {
            gate = CompletableDeferred()
            val model = ChangeLogViewModel(counted, ConnectivityUpdates { network })
            val shown = screen(model)
            model.open("l1", ZoneOffset.UTC)
            runCurrent()
            shown.cancel()
            advanceTimeBy(5_001)
            online(false)
            gate?.complete(Unit)
            runCurrent()
            online(true)
            screen(model)
            runCurrent()
            model.lines().size shouldBe 1
        }

    @Test
    fun aFirstReadThatEndsWithGapsWhileTheScreenIsGoneIsMadeAgain() =
        test {
            world.unsent(me, LoggedWhat.Check(true), "Unsent")
            gate = CompletableDeferred()
            val model = ChangeLogViewModel(counted, ConnectivityUpdates { network })
            val shown = screen(model)
            model.open("l1", ZoneOffset.UTC)
            runCurrent()
            shown.cancel()
            advanceTimeBy(5_001)
            // Only the fake's phone and the network flow: nothing follows the network now.
            online(false)
            gate?.complete(Unit)
            runCurrent()
            network.emit(true)
            screen(model)
            runCurrent()
            reads shouldBe 2
        }

    @Test
    fun offlineWithNothingOnThePhoneLoadsByItselfWhenOnline() =
        test {
            world.online(me, false)
            network.emit(false)
            val model = opened()
            model.uiState.value shouldBe ChangeLogUiState.NotOnPhone
            online(true)
            model.lines().size shouldBe 1
        }

    @Test
    fun backOnlineReadsTheFirstPageOnceNotOncePerChangeOfTheNetwork() =
        test {
            val model = opened()
            online(false)
            model.shown().offline shouldBe true
            model.lines().size shouldBe 1
            reads shouldBe 1
            gate = CompletableDeferred()
            repeat(3) {
                online(true)
                online(false)
            }
            online(true)
            reads shouldBe 2
            gate?.complete(Unit)
            runCurrent()
            // The one running, and one more for all the returns during it.
            reads shouldBe 3
            model.shown().offline shouldBe false
        }

    @Test
    fun anUnsentLineGetsItsTimeWhenSentAndARefusedOneGoes() =
        test(lines = 0) {
            val sent = world.unsent(me, LoggedWhat.Check(true), "Sent")
            val refused = world.unsent(me, LoggedWhat.Check(false), "Refused")
            val model = opened()
            model.lines().map { it.line.at } shouldBe listOf(null, null)
            sent.send()
            refused.refuse()
            runCurrent()
            val left = model.lines().single().line
            left.at shouldNotBe null
            (left.what as LineWhat.Checked).name shouldBe "Sent"
            reads shouldBe 1
        }

    @Test
    fun aFirstPageThatCannotBeReadIsTheFullErrorUntilRetryWorks() =
        test {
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
    fun tryAgainTakesTheReadAlreadyOnItsWay() =
        test {
            world.failReads(world.creator, true)
            val model = opened()
            gate = CompletableDeferred()
            online(false)
            online(true)
            reads shouldBe 2
            model.retry()
            runCurrent()
            gate?.complete(Unit)
            advanceTimeBy(1_001)
            reads shouldBe 2
            model.uiState.value shouldBe ChangeLogUiState.Failed(offline = false, retrying = false)
        }

    @Test
    fun aFailedReadAfterBeingOfflineKeepsTheUnsentLinesUnderANotice() =
        test {
            world.unsent(me, LoggedWhat.Check(true), "Unsent")
            val model = opened()
            // Only the network flow: the fake would send the change when its phone is back.
            network.emit(false)
            world.failReads(world.creator, true)
            network.emit(true)
            runCurrent()
            model.shown().unread shouldBe true
            model.lines().map { it.line.at == null } shouldBe listOf(true, false)
            model.showOlder()
            runCurrent()
            model.shown().problem shouldBe null
            gate = CompletableDeferred()
            model.retry()
            runCurrent()
            val before = reads to olders
            model.showOlder()
            gate?.complete(Unit)
            advanceTimeBy(1_001)
            // Neither read: the retry failed, so there is nothing to show older lines below.
            (reads to olders) shouldBe before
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

    // trace: M3-24.5.10 LIST-08.12
    @Test
    fun theNoticeIsNumberedAsItComesAndAgainWhenARetryFails() =
        test {
            val model = opened()
            model.shown().told shouldBe 0
            network.emit(false)
            world.failReads(world.creator, true)
            network.emit(true)
            runCurrent()
            val first = model.shown().told
            model.shown().unread shouldBe true
            first shouldBeGreaterThan 0
            model.retry()
            runCurrent()
            model.shown().told shouldBe first
            advanceTimeBy(1_001)
            val second = model.shown().told
            second shouldBeGreaterThan first
            world.failReads(world.creator, false)
            model.retry()
            advanceTimeBy(1_001)
            model.shown().unread shouldBe false
            // A notice of a log opened anew does not pass for one already read out.
            model.close()
            model.open("l1", ZoneOffset.UTC)
            runCurrent()
            network.emit(false)
            world.failReads(world.creator, true)
            network.emit(true)
            runCurrent()
            model.shown().told shouldBeGreaterThan second
        }

    // trace: M3-24.5.10 LIST-08.12
    @Test
    fun backOnlineAnOldFailureIsNotReadOutWhileTheLogIsReadAgain() =
        test {
            val model = opened()
            network.emit(false)
            world.failReads(world.creator, true)
            network.emit(true)
            runCurrent()
            val first = model.shown().told
            network.emit(false)
            runCurrent()
            gate = CompletableDeferred()
            network.emit(true)
            runCurrent()
            // The notice of the lines' gaps stays, under the number that was read out.
            model.shown().unread shouldBe true
            model.shown().told shouldBe first
            gate?.complete(Unit)
            runCurrent()
            model.shown().told shouldBeGreaterThan first
        }

    // trace: M3-24.5.10 LIST-08.12
    @Test
    fun aRetryTappedWhileTheLogIsReadAgainNumbersItsFailureOnce() =
        test {
            val model = opened()
            network.emit(false)
            world.failReads(world.creator, true)
            network.emit(true)
            runCurrent()
            val first = model.shown().told
            network.emit(false)
            runCurrent()
            gate = CompletableDeferred()
            network.emit(true)
            runCurrent()
            model.retry()
            runCurrent()
            gate?.complete(Unit)
            advanceTimeBy(1_001)
            model.shown().told shouldBe first + 1
        }

    @Test
    fun showOlderWaitsForARetryThatWorksAndThenReads() =
        test(lines = ChangeLog.PAGE + 1) {
            val model = opened()
            network.emit(false)
            world.failReads(world.creator, true)
            network.emit(true)
            runCurrent()
            world.failReads(world.creator, false)
            gate = CompletableDeferred()
            model.retry()
            runCurrent()
            model.showOlder()
            runCurrent()
            olders shouldBe 0
            gate?.complete(Unit)
            runCurrent()
            olders shouldBe 1
            model.lines().size shouldBe ChangeLog.PAGE + 1
        }

    @Test
    fun showOlderAndTryAgainTakeOneTapAtATime() =
        test(lines = ChangeLog.PAGE + 1) {
            val model = opened()
            gate = CompletableDeferred()
            model.showOlder()
            runCurrent()
            model.shown().loadingOlder shouldBe true
            model.showOlder()
            gate?.complete(Unit)
            runCurrent()
            olders shouldBe 1
            model.shown().loadingOlder shouldBe false
            gate = null
            model.retry()
            runCurrent()
            model.retry()
            advanceTimeBy(1_001)
            reads shouldBe 2
        }

    @Test
    fun anotherListOrCloseEndsTheLogBefore() =
        test {
            val model = opened()
            model.open("l2", ZoneOffset.UTC)
            runCurrent()
            opens shouldBe listOf("l1", "l2")
            network.subscriptionCount.value shouldBe 1
            model.close()
            runCurrent()
            network.subscriptionCount.value shouldBe 0
        }

    @Test
    fun aFailedReadOfAnEmptyLogIsNeverShownAsEmpty() =
        test(lines = 0) {
            val model = opened()
            model.shown().text.rows shouldBe emptyList()
            online(false)
            world.failReads(world.creator, true)
            online(true)
            model.uiState.value shouldBe ChangeLogUiState.Failed(offline = false, retrying = false)
        }

    @Test
    fun showOlderOfflineOrFailedSaysSoAndKeepsTheLines() =
        test(lines = ChangeLog.PAGE + 1) {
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
            world.failReads(world.creator, false)
            gate = CompletableDeferred()
            model.showOlder()
            runCurrent()
            // The next tap takes the old problem away at once, not only when it has read.
            model.shown().problem shouldBe null
            gate?.complete(Unit)
            runCurrent()
            model.lines().size shouldBe ChangeLog.PAGE + 1
            (model.shown().text.end is LogEnd.More) shouldBe false
            world.leave()
            model.showOlder()
            runCurrent()
            model.uiState.value shouldBe ChangeLogUiState.ListLost
        }

    private fun ChangeLogViewModel.lineKeys() = lines().map { "${it.line.logId}/${it.line.entryId}" }

    // trace: M3-24.5.11 LIST-08.6
    @Test
    fun showOlderNamesTheFirstNewLineUntilItHasTheFocus() =
        test(lines = ChangeLog.PAGE + 3) {
            val model = opened()
            model.shown().firstNew shouldBe null
            model.showOlder()
            runCurrent()
            model.lines().size shouldBe ChangeLog.PAGE + 3
            model.shown().firstNew shouldBe model.lineKeys()[ChangeLog.PAGE]
            model.shown().addedNothing shouldBe false
            model.focusShown()
            runCurrent()
            model.shown().firstNew shouldBe null
        }

    // trace: M3-24.5.11 LIST-08.6
    @Test
    fun aFirstNewLineNotYetFocusedIsForgottenAtTheNextTapAndAtARead() =
        test(lines = 2 * ChangeLog.PAGE + 1) {
            val model = opened()
            model.showOlder()
            runCurrent()
            model.shown().firstNew shouldNotBe null
            gate = CompletableDeferred()
            model.showOlder()
            runCurrent()
            model.shown().firstNew shouldBe null
            gate?.complete(Unit)
            runCurrent()
            model.shown().firstNew shouldNotBe null
            online(false)
            online(true)
            model.shown().firstNew shouldBe null
        }

    // trace: M3-24.5.11 LIST-08.6
    @Test
    fun aShowOlderThatAddsNoLineSaysSoUntilTheNextTapOrRead() =
        test(lines = ChangeLog.PAGE + 1) {
            val model = opened()
            olderAddsNothing = true
            model.showOlder()
            runCurrent()
            model.shown().addedNothing shouldBe true
            model.shown().firstNew shouldBe null
            gate = CompletableDeferred()
            olderAddsNothing = false
            model.showOlder()
            runCurrent()
            model.shown().addedNothing shouldBe false
            gate?.complete(Unit)
            runCurrent()
            olderAddsNothing = true
            model.showOlder()
            runCurrent()
            model.shown().addedNothing shouldBe true
            online(false)
            online(true)
            model.shown().addedNothing shouldBe false
        }

    // trace: M3-24.5.11 LIST-08.9
    @Test
    fun aShowOlderThatFailsDoesNotSayThatItLookedBack() =
        test(lines = ChangeLog.PAGE + 1) {
            val model = opened()
            online(false)
            model.showOlder()
            runCurrent()
            model.shown().problem shouldBe OlderProblem.NeedsConnection
            model.shown().addedNothing shouldBe false
            model.shown().firstNew shouldBe null
        }

    // trace: M3-24.5.11 LIST-08.6
    @Test
    fun aLineOfMineThatCameAtTheTopIsNotTheFirstNewOne() =
        test(lines = ChangeLog.PAGE + 3) {
            val model = opened()
            world.write(me, LoggedWhat.Check(true), "Elsewhere")
            model.showOlder()
            runCurrent()
            model.lines().size shouldBe ChangeLog.PAGE + 4
            model.shown().firstNew shouldBe model.lineKeys()[ChangeLog.PAGE + 1]
        }
}
