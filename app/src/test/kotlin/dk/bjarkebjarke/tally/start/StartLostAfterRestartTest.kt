package dk.bjarkebjarke.tally.start

import dk.bjarkebjarke.tally.domain.list.LostAfterRestart
import dk.bjarkebjarke.tally.domain.list.QueuedChange
import dk.bjarkebjarke.tally.domain.list.QueuedRecord
import dk.bjarkebjarke.tally.domain.list.Wanted
import dk.bjarkebjarke.tally.domain.start.HouseholdNotice
import dk.bjarkebjarke.tally.domain.start.StartStep
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakeLists
import dk.bjarkebjarke.tally.testing.FakeQueuedChangeStore
import dk.bjarkebjarke.tally.testing.FakeServerCopy
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import org.junit.Test

// trace: M2-213 SYNC-02.7

@OptIn(ExperimentalCoroutinesApi::class)
class StartLostAfterRestartTest {
    private val scope = TestScope()
    private val store = FakeQueuedChangeStore().apply { changes = listOf(QueuedChange("old/1", "l", "i", Wanted())) }
    private val online = CompletableDeferred<Unit>()
    private val record = QueuedRecord(store, scope.backgroundScope)
    private val server = FakeServerCopy().apply { onRead = { online.await() } }
    private val lost = LostAfterRestart(record, server, FakeConnectivity())
    private val start = StartListDeletes(FakeLists("me"), noPrune(), lost, scope.backgroundScope)

    /** The start showed each of [steps] offline, and then was online: the loss is told of [times] times. */
    private fun told(
        times: Int,
        vararg steps: StartStep,
    ) {
        var told = 0
        val collecting = lost.found.onEach { told++ }.launchIn(scope.backgroundScope)
        steps.forEach {
            start.shown(StartUiState.Ready(it))
            scope.runCurrent()
        }
        if (!online.isCompleted) told shouldBe 0
        online.complete(Unit)
        scope.runCurrent()
        told shouldBe times
        collecting.cancel()
    }

    @Test
    fun aNoticeStartsOneWaitingCheck() = StartStep.Notice(HouseholdNotice.Removed(null)).let { told(1, it, it) }

    @Test
    fun aStartStoppedByAGateChecksNothing() = told(0, StartStep.VerifyEmail)

    @Test
    fun aSignOutEndsTheCheckAndTheNextHomeStartsOne() = told(1, StartStep.Home, StartStep.SignIn, StartStep.Home)

    /** R1-02 of #1496: a start offline with nothing left to send; also a screen that ended before the message did. */
    @Test
    fun theNextHomeChecksAgainOnceACheckEndedAsLongAsALossIsNotToldOf() {
        server.unanswered += 1..5
        told(0, StartStep.Home)
        scope.advanceTimeBy(60_000)
        server.reads shouldBe 5
        told(1, StartStep.Home)
        told(1, StartStep.Home)
        lost.told()
        told(0, StartStep.Home)
    }
}
