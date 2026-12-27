package dk.bjarkebjarke.tally.openlist

import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListSharing
import dk.bjarkebjarke.tally.domain.list.Lists
import dk.bjarkebjarke.tally.domain.list.TallyList
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakeLists
import dk.bjarkebjarke.tally.testing.FakeSessionState
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.time.Instant

// trace: M2-34 VIS-02.1 VIS-04.1 SYNC-03.1
// trace: M2-180.4
// trace: M2-180.5
// trace: M2-333

/** M2-34 (VIS-02, VIS-04): the share and stop-sharing confirmations, with fakes. */
@OptIn(ExperimentalCoroutinesApi::class)
class ShareListViewModelTest {
    private val lists =
        FakeLists("sam", "h1").apply {
            seed(TallyList("own", ListKind.PLAIN, "Games", "sam", null, Instant.EPOCH, Instant.EPOCH, 3, 0))
            seed(TallyList("shared", ListKind.PLAIN, "Films", "sam", "h1", Instant.EPOCH, Instant.EPOCH, 1, 0))
        }
    private val connectivity = FakeConnectivity()
    private val session = FakeSessionState(signedIn = true)

    @Before
    fun mainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetDispatcher() = Dispatchers.resetMain()

    private fun model() = ShareListViewModel(lists, connectivity, session)

    private fun sharedWith(id: String) = lists.all.first { it.id == id }.sharedWith

    @Test
    fun theConfirmationIsClosedUntilOpened() {
        model().uiState.value shouldBe ShareUiState()
    }

    @Test
    fun opensNamingTheHouseholdForTheList() {
        val model = model().apply { open("own", ShareKind.Share, "Home") }
        model.uiState.value shouldBe ShareUiState(ShareAsk(ShareKind.Share, "Home"))
        model.isFor("own") shouldBe true
        model.isFor("shared") shouldBe false
    }

    @Test
    fun confirmShareSharesOnlyThatListAndCloses() {
        val model = model().apply { open("own", ShareKind.Share, "Home") }
        model.confirm()
        sharedWith("own") shouldBe "h1"
        model.uiState.value shouldBe ShareUiState()
    }

    @Test
    fun confirmStopMakesTheListPrivateAgain() {
        val model = model().apply { open("shared", ShareKind.Stop, "Home") }
        model.confirm()
        sharedWith("shared") shouldBe null
        sharedWith("own") shouldBe null
        model.uiState.value shouldBe ShareUiState()
    }

    @Test
    fun cancelChangesNothing() {
        val model = model().apply { open("own", ShareKind.Share, "Home") }
        model.cancel()
        sharedWith("own") shouldBe null
        model.uiState.value shouldBe ShareUiState()
    }

    @Test
    fun offlineNothingChangesAndTheScreenSaysItNeedsAConnection() {
        connectivity.online = false
        val model = model().apply { open("own", ShareKind.Share, "Home") }
        model.confirm()
        sharedWith("own") shouldBe null
        model.uiState.value shouldBe ShareUiState(message = ShareMessage.NeedsConnection)
    }

    @Test
    fun offlineStopSharingLeavesTheListShared() {
        connectivity.online = false
        val model = model().apply { open("shared", ShareKind.Stop, "Home") }
        model.confirm()
        sharedWith("shared") shouldBe "h1"
        model.uiState.value.message shouldBe ShareMessage.NeedsConnection
    }

    @Test
    fun aRefusedChangeSaysSo() {
        val model = model().apply { open("shared", ShareKind.Share, "Home") } // already shared: nothing to share
        model.confirm()
        model.uiState.value shouldBe ShareUiState(message = ShareMessage.Failed)
    }

    @Test
    fun theMessageIsShownOnce() {
        connectivity.online = false
        val model = model().apply { open("own", ShareKind.Share, "Home") }
        model.confirm()
        model.messageShown()
        model.uiState.value shouldBe ShareUiState()
    }

    /** A model whose confirm waits for [answer]. */
    private fun waiting(answer: CompletableDeferred<Unit>) =
        ShareListViewModel(
            object : Lists by lists {
                override suspend fun share(listId: String): ListSharing {
                    answer.await()
                    return ListSharing.Failed
                }
            },
            connectivity,
            session,
        )

    @Test
    fun aMessageForAClosedListIsDroppedAlsoOnTheNextList() {
        val answer = CompletableDeferred<Unit>()
        val model = waiting(answer).apply { open("own", ShareKind.Share, "Home") }
        model.confirm()
        model.closed("own")
        model.open("shared", ShareKind.Stop, "Home")
        answer.complete(Unit)
        model.uiState.value shouldBe ShareUiState(ShareAsk(ShareKind.Stop, "Home"))
    }

    @Test
    fun aMessageForAListClosedAndOpenedAgainIsDropped() {
        val answer = CompletableDeferred<Unit>()
        val model = waiting(answer).apply { open("own", ShareKind.Share, "Home") }
        model.confirm()
        model.closed("own")
        model.open("own", ShareKind.Share, "Home")
        answer.complete(Unit)
        model.uiState.value shouldBe ShareUiState(ShareAsk(ShareKind.Share, "Home"))
    }

    @Test
    fun closingAnotherListKeepsTheMessageThatIsStillToCome() {
        val answer = CompletableDeferred<Unit>()
        val model = waiting(answer).apply { open("own", ShareKind.Share, "Home") }
        model.confirm()
        model.closed("shared")
        answer.complete(Unit)
        model.uiState.value shouldBe ShareUiState(message = ShareMessage.Failed)
    }

    @Test
    fun aMessageWaitingToBeShownGoesWithItsList() {
        connectivity.online = false
        val model = model().apply { open("own", ShareKind.Share, "Home") }
        model.confirm()
        model.closed("own")
        model.uiState.value shouldBe ShareUiState()
    }

    @Test
    fun confirmWhileClosedDoesNothing() {
        val model = model()
        model.confirm()
        model.uiState.value shouldBe ShareUiState()
        sharedWith("own") shouldBe null
    }

    @Test
    fun aSignOutDropsTheConfirmation() {
        val model = model().apply { open("own", ShareKind.Share, "Home") }
        session.signedIn = false
        model.uiState.value shouldBe ShareUiState()
        model.isFor("own") shouldBe false
    }

    @Test
    fun aSignOutDropsTheMessage() {
        connectivity.online = false
        val model = model().apply { open("own", ShareKind.Share, "Home") }
        model.confirm()
        session.signedIn = false
        model.uiState.value shouldBe ShareUiState()
        model.messageIsFor("own") shouldBe false
    }

    @Test
    fun aMessageThatComesAfterASignOutIsDropped() {
        val answer = CompletableDeferred<Unit>()
        val model = waiting(answer).apply { open("own", ShareKind.Share, "Home") }
        model.confirm()
        session.signedIn = false
        answer.complete(Unit)
        model.uiState.value shouldBe ShareUiState()
    }
}
