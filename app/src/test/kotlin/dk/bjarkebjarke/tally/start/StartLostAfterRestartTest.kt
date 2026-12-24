package dk.bjarkebjarke.tally.start

import dk.bjarkebjarke.tally.domain.list.LostAfterRestart
import dk.bjarkebjarke.tally.domain.list.QueuedChange
import dk.bjarkebjarke.tally.domain.list.QueuedRecord
import dk.bjarkebjarke.tally.domain.list.Wanted
import dk.bjarkebjarke.tally.domain.start.StartStep
import dk.bjarkebjarke.tally.testing.FakeLists
import dk.bjarkebjarke.tally.testing.FakeQueuedChangeStore
import dk.bjarkebjarke.tally.testing.FakeServerCopy
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import org.junit.Test

// trace: M2-213 SYNC-02.7

/** M2-213: a signed-in start checks once what an earlier process left unanswered, when the connection is there. */
@OptIn(ExperimentalCoroutinesApi::class)
class StartLostAfterRestartTest {
    private val scope = TestScope()
    private val store = FakeQueuedChangeStore().apply { changes = listOf(QueuedChange("old/1", "l", "i", Wanted())) }
    private val online = CompletableDeferred<Unit>()
    private val record = QueuedRecord(store, scope.backgroundScope)
    private val lost = LostAfterRestart(record, FakeServerCopy().apply { onRead = { online.await() } })
    private val start = StartListDeletes(FakeLists("me"), noPrune(), lost, scope.backgroundScope)

    /** The start showed each of [steps] offline, and then was online: the loss is told of [times] times. */
    private fun told(
        times: Int,
        vararg steps: StartStep,
    ) {
        var told = 0
        lost.found.onEach { told++ }.launchIn(scope.backgroundScope)
        steps.forEach {
            start.shown(StartUiState.Ready(it))
            scope.runCurrent()
        }
        told shouldBe 0
        online.complete(Unit)
        scope.runCurrent()
        told shouldBe times
    }

    @Test
    fun theHomeStartsOneCheckWhichWaitsForTheServer() = told(1, StartStep.VerifyEmail, StartStep.Home, StartStep.Home)

    @Test
    fun aStartStoppedByAGateChecksNothing() = told(0, StartStep.VerifyEmail)

    @Test
    fun aSignOutEndsAWaitingCheck() = told(0, StartStep.Home, StartStep.SignIn)
}
