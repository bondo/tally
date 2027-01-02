package dk.bjarkebjarke.tally.openlist

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListSharing
import dk.bjarkebjarke.tally.domain.list.Lists
import dk.bjarkebjarke.tally.domain.list.Sharing
import dk.bjarkebjarke.tally.domain.list.TallyList
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakeLists
import dk.bjarkebjarke.tally.testing.FakeSessionState
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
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
// trace: M2-335 VIS-02.1 VIS-04.1
// trace: M2-335.1 VIS-02.1 VIS-04.1 SYNC-03.1
// trace: M2-372.1 SYNC-01.7
// trace: M2-335.1.1 SYNC-03.1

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
    private val scope = TestScope(UnconfinedTestDispatcher())

    @Before
    fun mainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetDispatcher() = Dispatchers.resetMain()

    private fun model(of: Lists = lists) = ShareListViewModel(SharingChanges(of, session, scope), connectivity, session)

    private fun ShareListViewModel.failed() = changing.value.failed.map { it.listId }

    private fun ShareListViewModel.onTheirWay() = changing.value.onTheirWay.keys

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
        model.uiState.value shouldBe ShareUiState(needsConnection = true)
    }

    @Test
    fun offlineStopSharingLeavesTheListShared() {
        connectivity.online = false
        val model = model().apply { open("shared", ShareKind.Stop, "Home") }
        model.confirm()
        sharedWith("shared") shouldBe "h1"
        model.uiState.value.needsConnection shouldBe true
    }

    @Test
    fun aRefusedChangeSaysSo() {
        lists.householdId = "h2" // the list is shared with another household
        val model = model().apply { open("shared", ShareKind.Share, "Home") }
        model.confirm()
        model.uiState.value shouldBe ShareUiState()
        model.failed() shouldBe listOf("shared")
        model.told(
            model.changing.value.failed
                .single(),
        )
        model.failed() shouldBe emptyList()
    }

    @Test // the list's own message tells of it, as the change is on the denials
    fun aFullPhoneClosesTheConfirmationWithNoMessageBesides() {
        val full =
            object : Lists by lists {
                override suspend fun share(listId: String) = ListSharing.NoRoom

                override suspend fun stopSharing(listId: String) = ListSharing.NoRoom
            }
        val model = model(full)
        for (kind in ShareKind.entries) {
            model.open("own", kind, "Home")
            model.confirm()
            model.uiState.value shouldBe ShareUiState()
            model.failed() shouldBe emptyList()
            model.onTheirWay() shouldBe emptySet() // the menu offers it again
        }
    }

    @Test
    fun aListThatIsAlreadyAsAskedSaysNothing() {
        val model = model()
        for ((id, kind) in listOf("shared" to ShareKind.Share, "own" to ShareKind.Stop)) {
            model.open(id, kind, "Home")
            model.confirm()
            model.uiState.value shouldBe ShareUiState()
            model.failed() shouldBe emptyList()
        }
        listOf(sharedWith("shared"), sharedWith("own")) shouldBe listOf("h1", null)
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
        model(
            object : Lists by lists {
                override suspend fun share(listId: String): ListSharing {
                    answer.await()
                    return ListSharing.Failed
                }
            },
        )

    /** Till M2-335.1 it was dropped: nobody was told that the list is not shared. */
    @Test
    fun aFailureOfAClosedListIsKeptAndIsNotForTheNextList() {
        val answer = CompletableDeferred<Unit>()
        val model = waiting(answer).apply { open("own", ShareKind.Share, "Home") }
        model.confirm()
        model.closed("own")
        model.open("shared", ShareKind.Stop, "Home")
        answer.complete(Unit)
        model.uiState.value shouldBe ShareUiState(ShareAsk(ShareKind.Stop, "Home"))
        model.failed() shouldBe listOf("own")
    }

    /** From the tap on Back, while the list still fades out, till it is opened again. */
    @Test
    fun aFailureIsForTheHomeWhileItsListIsLeft() {
        val answer = CompletableDeferred<Unit>()
        val model = waiting(answer).apply { listOf("own", "shared").forEach(::opened) }
        model.confirmed("own", ShareKind.Share)
        answer.complete(Unit)
        val away = { model.failedAway.value.map { it.listId } }
        model.left("shared")
        away() shouldBe emptyList()
        model.left("own")
        away() shouldBe listOf("own")
        model.opened("own")
        away() shouldBe emptyList()
        model.closed("own")
        away() shouldBe listOf("own")
        model.told(model.failedAway.value.single())
        away() shouldBe emptyList()
    }

    /** #1885: the answer of a change that landed was lost. Nothing is known of a list that is not read yet. */
    @Test
    fun aChangeThatFailedWasMadeOnceItsListIsAsAsked() {
        val states = listOf(null, Sharing.Private, Sharing.Shared(null), Sharing.Shared("Anna"))
        val changes = Slow(lists, ListSharing.Failed).apply { answer.complete(Unit) }
        val model = model(changes)
        model.confirmed("own", ShareKind.Share)
        model.confirmed("shared", ShareKind.Stop)
        val (share, stop) = model.changing.value.failed
        states.map(share::wasMade) shouldBe listOf(false, false, true, true)
        states.map(stop::wasMade) shouldBe listOf(false, true, false, false)
    }

    @Test
    fun aFailureOfAListClosedAndOpenedAgainIsKept() {
        val answer = CompletableDeferred<Unit>()
        val model = waiting(answer).apply { open("own", ShareKind.Share, "Home") }
        model.confirm()
        model.closed("own")
        model.open("own", ShareKind.Share, "Home")
        answer.complete(Unit)
        model.uiState.value shouldBe ShareUiState(ShareAsk(ShareKind.Share, "Home"))
        model.failed() shouldBe listOf("own")
    }

    @Test
    fun closingAnotherListKeepsTheMessageThatIsStillToCome() {
        val answer = CompletableDeferred<Unit>()
        val model = waiting(answer).apply { open("own", ShareKind.Share, "Home") }
        model.confirm()
        model.closed("shared")
        answer.complete(Unit)
        model.failed() shouldBe listOf("own")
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
        model.failed() shouldBe emptyList()
    }

    @Test
    fun aFailureNotToldYetIsNotToldAfterASignOut() {
        lists.householdId = "h2"
        val model = model().apply { confirmed("shared", ShareKind.Share) }
        model.failed() shouldBe listOf("shared")
        session.signedIn = false
        model.failed() shouldBe emptyList()
    }

    /** The changes sent so far; each waits for [answer], then says [came] and is made if that is Done. */
    private class Slow(
        private val lists: FakeLists,
        private val came: ListSharing = ListSharing.Done,
    ) : Lists by lists {
        val answer = CompletableDeferred<Unit>()
        val sent = mutableListOf<String>()

        override suspend fun share(listId: String) = send("share $listId") { lists.share(listId) }

        override suspend fun stopSharing(listId: String) = send("stop $listId") { lists.stopSharing(listId) }

        private suspend fun send(
            change: String,
            made: suspend () -> ListSharing,
        ): ListSharing {
            sent += change
            answer.await()
            return if (came == ListSharing.Done) made() else came
        }
    }

    private fun ShareListViewModel.confirmed(
        id: String,
        kind: ShareKind,
    ) {
        open(id, kind, "Home")
        confirm()
    }

    /** R1-03 of #1803: Back from the Lists screen on Android 8 to 11 finishes the activity, and its view models go. */
    @Test
    fun aConfirmedChangeIsMadeThoughItsActivityFinishedWhileItWasOnItsWay() {
        val slow = Slow(lists)
        for ((id, kind) in listOf("own" to ShareKind.Share, "shared" to ShareKind.Stop)) {
            val activity = ViewModelStore()
            val factory = viewModelFactory { initializer { model(slow) } }
            ViewModelProvider(activity, factory)[ShareListViewModel::class.java].confirmed(id, kind)
            activity.clear()
        }
        slow.answer.complete(Unit)
        listOf(sharedWith("own"), sharedWith("shared")) shouldBe listOf("h1", null)
    }

    /** S1-02 of #1803: the phone's list looks private till the server answered, so Share is still offered. */
    @Test
    fun aSecondShareOfAListWhileItsFirstIsOnItsWayIsNotSent() {
        val slow = Slow(lists)
        val model = model(slow)
        repeat(2) { model.confirmed("own", ShareKind.Share) }
        slow.sent shouldBe listOf("share own")
        slow.answer.complete(Unit)
        model.failed() shouldBe emptyList() // no "Could not change sharing" about a list that is shared
        sharedWith("own") shouldBe "h1"
    }

    /** Till M2-335.1 a Stop was sent beside the Share of its list: now the menu has both off till the first ended. */
    @Test
    fun whileAChangeIsOnItsWayOnlyThoseOfOtherListsAreSent() {
        val slow = Slow(lists)
        val model = model(slow)
        val confirms = listOf("own" to ShareKind.Share, "own" to ShareKind.Stop, "shared" to ShareKind.Stop)
        for ((id, kind) in confirms) model.confirmed(id, kind)
        slow.sent shouldBe listOf("share own", "stop shared")
        model.onTheirWay() shouldBe setOf("own", "shared")
        slow.answer.complete(Unit)
        model.onTheirWay() shouldBe emptySet()
        model.confirmed("own", ShareKind.Stop)
        slow.sent shouldBe listOf("share own", "stop shared", "stop own")
    }

    /** The list was left, opened again and shared again there: that screen waits for the answer of the first. */
    @Test
    fun aSecondShareThatIsNotSentIsToldThatTheFirstFailedAndThenAThirdIsSent() {
        val slow = Slow(lists, ListSharing.Failed)
        val model = model(slow).apply { confirmed("own", ShareKind.Share) }
        model.closed("own")
        model.confirmed("own", ShareKind.Share)
        slow.answer.complete(Unit)
        slow.sent shouldBe listOf("share own")
        model.failed() shouldBe listOf("own")
        model.confirmed("own", ShareKind.Share)
        slow.sent shouldBe listOf("share own", "share own")
    }

    @Test
    fun aFailureIsNotToldOfOnceItsListIsTriedAgain() {
        lists.householdId = "h2"
        val model = model().apply { confirmed("shared", ShareKind.Share) }
        model.confirmed("own", ShareKind.Share) // another list
        model.failed() shouldBe listOf("shared")
        lists.householdId = "h1"
        model.confirmed("shared", ShareKind.Share)
        model.failed() shouldBe emptyList()
    }

    /** Back on Android 8 to 11 finished the activity: the next one has a new model. */
    @Test
    fun anotherActivityKnowsWhatIsOnItsWayAndThatItFailed() {
        val slow = Slow(lists, ListSharing.Failed)
        val changes = SharingChanges(slow, session, scope)
        val activity = ViewModelStore()
        val factory = viewModelFactory { initializer { ShareListViewModel(changes, connectivity, session) } }
        ViewModelProvider(activity, factory)[ShareListViewModel::class.java].confirmed("own", ShareKind.Share)
        activity.clear()
        val next = ShareListViewModel(changes, connectivity, session)
        next.onTheirWay() shouldBe setOf("own")
        next.confirmed("own", ShareKind.Share)
        slow.sent shouldBe listOf("share own")
        slow.answer.complete(Unit)
        next.onTheirWay() shouldBe emptySet()
        next.failed() shouldBe listOf("own")
        val later = ShareListViewModel(changes, connectivity, session)
        later.failedAway.value.map { it.listId } shouldBe listOf("own") // its home tells
    }

    /** The answer of a change from before a sign-out comes while the same change, confirmed since, is on its way. */
    @Test
    fun anAnswerFromBeforeASignOutLeavesTheChangeAfterItOnItsWay() {
        val answers = List(2) { CompletableDeferred<ListSharing>() }
        val left = answers.iterator()
        val model =
            model(
                object : Lists by lists {
                    override suspend fun share(listId: String) = left.next().await()
                },
            )
        model.confirmed("own", ShareKind.Share)
        session.signedIn = false
        session.signedIn = true
        model.confirmed("own", ShareKind.Share)
        answers[0].complete(ListSharing.Failed)
        model.onTheirWay() shouldBe setOf("own")
        model.failed() shouldBe emptyList()
    }

    /** A sign-out that waits no longer ends Firestore, and a change on its way then is never answered. */
    @Test
    fun aChangeThatASignOutLeftUnansweredIsSentWhenItIsConfirmedAgain() {
        val slow = Slow(lists)
        val model = model(slow).apply { confirmed("shared", ShareKind.Stop) }
        session.signedIn = false
        session.signedIn = true
        model.confirmed("shared", ShareKind.Stop)
        slow.sent shouldBe listOf("stop shared", "stop shared")
    }
}
