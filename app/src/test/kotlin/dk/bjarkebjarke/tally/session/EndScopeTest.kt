package dk.bjarkebjarke.tally.session

import dk.bjarkebjarke.tally.domain.session.LocalUserData
import dk.bjarkebjarke.tally.domain.session.SignedOutCleanup
import dk.bjarkebjarke.tally.testing.FakeSessionState
import dk.bjarkebjarke.tally.testing.endAndAwait
import dk.bjarkebjarke.tally.testing.sessionEnds
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Test

// trace: M2-242

/**
 * #1466: a flow test ends the application scope of its graph, and nothing of that scope may run during the next test:
 * its clear could ask the process's one Firestore registry for an instance that test has started.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class EndScopeTest {
    /** A clear that, like Firestore's, finishes also when cancelled, at [finish]. */
    private class SlowClear : LocalUserData {
        val finish = CompletableDeferred<Unit>()
        var started = 0

        override suspend fun awaitPendingWrites() = true

        override suspend fun awaitRefusedChanges() = Unit

        override fun unsentChangesSeen() = false

        override suspend fun clear(): Boolean =
            withContext(NonCancellable) {
                started++
                finish.await()
                true
            }
    }

    private val session = FakeSessionState(signedIn = false)
    private val userData = SlowClear()

    private fun TestScope.watching(): CoroutineScope =
        CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler)).also {
            SignedOutCleanup(session, userData, it, sessionEnds()).start()
            runCurrent()
        }

    @Test
    fun theEndWaitsForAClearThatRuns() =
        runTest {
            val scope = watching()
            userData.started shouldBe 1

            val end = launch { scope.endAndAwait() }
            runCurrent()
            end.isCompleted shouldBe false

            userData.finish.complete(Unit)
            runCurrent()
            end.isCompleted shouldBe true
        }

    @Test
    fun theEndDoesNotWaitForAWatcherThatOnlyWatches() =
        runTest {
            session.signedIn = true
            val scope = watching()

            val end = launch { scope.endAndAwait() }
            runCurrent()

            end.isCompleted shouldBe true
            userData.started shouldBe 0
        }

    @Test
    fun aSignOutAfterTheEndStartsNoClear() =
        runTest {
            session.signedIn = true
            val scope = watching()
            launch { scope.endAndAwait() }
            runCurrent()

            session.signedIn = false
            runCurrent()

            userData.started shouldBe 0
        }
}
