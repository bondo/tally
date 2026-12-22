package dk.bjarkebjarke.tally.start

import dk.bjarkebjarke.tally.domain.list.LastOpenedPrune
import dk.bjarkebjarke.tally.domain.list.ListDeletion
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
            override suspend fun finishDeletes(): Map<String, ListDeletion> = awaitCancellation()
        }
    private val start = StartListDeletes(lists, prune, scope)

    @After
    fun endScope() {
        scope.cancel()
    }

    private fun show(step: StartStep) {
        start.shown(StartUiState.Ready(step))
        scope.runCurrent()
    }

    @Test
    fun theHomeDropsTheTimesOfListsTheServerNoLongerShows() {
        server.answer = setOf("kept")
        show(StartStep.Home)
        store.times shouldBe mapOf("kept" to 1L)
    }

    @Test
    fun aHouseholdNoticeOverTheHomePrunesToo() {
        server.answer = setOf("kept")
        show(StartStep.Notice(HouseholdNotice.Removed("Home")))
        store.times shouldBe mapOf("kept" to 1L)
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
    fun nothingIsReadOrDroppedBeforeTheSignedInGatesPass() {
        server.answer = emptySet()
        listOf(StartStep.Update, StartStep.SignIn, StartStep.VerifyEmail, StartStep.EnterName).forEach { show(it) }
        server.collecting shouldBe 0
        store.times shouldBe all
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
}
