package dk.bjarkebjarke.tally.start

import dk.bjarkebjarke.tally.domain.list.FinishedDeletes
import dk.bjarkebjarke.tally.domain.list.LastOpenedPrune
import dk.bjarkebjarke.tally.domain.list.Lists
import dk.bjarkebjarke.tally.domain.start.HouseholdNotice
import dk.bjarkebjarke.tally.domain.start.StartStep
import dk.bjarkebjarke.tally.testing.FakeLastOpenedStore
import dk.bjarkebjarke.tally.testing.FakeLists
import dk.bjarkebjarke.tally.testing.FakeServerListIds
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import org.junit.After
import org.junit.Test

// trace: M2-175

/** M2-175 (L18, review C-10): a signed-in start prunes the last-opened times once the server has said what is there. */
@OptIn(ExperimentalCoroutinesApi::class)
class StartLastOpenedPruneTest {
    private val scope = TestScope()
    private val server = FakeServerListIds()
    private val store = FakeLastOpenedStore(mapOf("kept" to 1L, "gone" to 2L))
    private val prune = LastOpenedPrune(server, store)
    private val all = mapOf("kept" to 1L, "gone" to 2L)

    /** The list deletes' resume never answers here, as offline: the prune must not wait for it. */
    private val lists =
        object : Lists by FakeLists("me") {
            override suspend fun finishDeletes(): FinishedDeletes = awaitCancellation()
        }
    private val start = StartListDeletes(lists, prune, noneLost(), scope)

    /** A resume that ends unanswered (M2-173), so each later home runs it again; [resumes] counts the runs. */
    private val unanswered =
        object : Lists by FakeLists("me") {
            override suspend fun finishDeletes() = FinishedDeletes(emptyMap(), answered = false).also { resumes++ }
        }
    private var resumes = 0

    @After
    fun endScope() {
        scope.cancel()
    }

    private fun show(step: StartStep) {
        start.shown(StartUiState.Ready(step))
        scope.runCurrent()
    }

    @Test
    fun offlineNothingIsDroppedUntilTheServerAnswers() {
        show(StartStep.Home)
        store.times shouldBe all

        server.answer = setOf("kept")
        scope.runCurrent()

        store.times shouldBe mapOf("kept" to 1L)
    }

    @Test
    fun aPruneTheServerNeverAnswersDoesNotHoldTheDeleteResume() {
        var resumed = false
        val resuming =
            object : Lists by FakeLists("me") {
                override suspend fun finishDeletes() =
                    FinishedDeletes(emptyMap(), answered = true).also { resumed = true }
            }
        StartListDeletes(resuming, prune, noneLost(), scope).shown(StartUiState.Ready(StartStep.Home))
        scope.runCurrent()
        resumed shouldBe true
    }

    @Test
    fun aSignOutEndsAWaitingPruneAndTheNextSignInStartsOneAgain() {
        show(StartStep.Home)
        server.collecting shouldBe 1

        show(StartStep.SignIn)
        server.collecting shouldBe 0

        show(StartStep.Home)
        show(StartStep.Home)
        server.collecting shouldBe 1
    }

    // trace: M2-173
    @Test
    fun aResumeThatRunsAgainStartsNoSecondPruneAndASignOutStillEndsTheFirst() {
        val start = StartListDeletes(unanswered, prune, noneLost(), scope)
        repeat(2) {
            start.shown(StartUiState.Ready(StartStep.Home))
            scope.runCurrent()
        }
        resumes shouldBe 2
        server.collecting shouldBe 1 // the prune still waits by itself, so the second resume adds none

        start.shown(StartUiState.Ready(StartStep.SignIn))
        scope.runCurrent()
        server.collecting shouldBe 0
        server.answer = emptySet() // too late for the user who signed out
        scope.runCurrent()
        store.times shouldBe all
    }

    // trace: M2-173
    @Test
    fun aResumeThatRunsAgainAfterThePruneEndedDoesNotPruneAgain() {
        val start = StartListDeletes(unanswered, prune, noneLost(), scope)
        server.answer = setOf("kept", "gone")
        start.shown(StartUiState.Ready(StartStep.Home))
        scope.runCurrent()

        server.answer = setOf("kept")
        start.shown(StartUiState.Ready(StartStep.Home))
        scope.runCurrent()
        resumes shouldBe 2
        store.times shouldBe all
    }
}
