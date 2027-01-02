package dk.bjarkebjarke.tally.openlist

import dk.bjarkebjarke.tally.domain.household.CurrentUser
import dk.bjarkebjarke.tally.domain.list.DeniedWrite
import dk.bjarkebjarke.tally.domain.list.ItemDenial
import dk.bjarkebjarke.tally.domain.list.Items
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.OpenList
import dk.bjarkebjarke.tally.domain.list.TallyList
import dk.bjarkebjarke.tally.testing.FakeCurrentMembership
import dk.bjarkebjarke.tally.testing.FakeHouseholdDetails
import dk.bjarkebjarke.tally.testing.FakeItems
import dk.bjarkebjarke.tally.testing.FakeLastOpenedStore
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.time.Instant

// trace: M2-128.1 SYNC-02.3 SYNC-02.4 SYNC-02.5 SYNC-02.6
// trace: M2-128.4.2 SYNC-02.4 SYNC-02.6

private fun list() = TallyList("l1", ListKind.PLAIN, "Indkøb", "sam", null, Instant.EPOCH, Instant.EPOCH, 0, 0)

/**
 * #964, M2-128: what was lost on a list not open waits, one message per kind where none is named (M2-266), until the
 * home has shown it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HomeNoticeTest {
    private val items = FakeItems("sam")
    private val me = FakeCurrentMembership().apply { user = CurrentUser("sam", "h1") }
    private val lost = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private var told = 0
    private val work = OpenListWork(lost = RestartLoss(lost) { told++ })
    private var shown: MutableStateFlow<OpenList>? = null // what the open list is, in place of the fake's
    private val source =
        object : Items by items {
            override fun open(listId: String) = shown ?: items.open(listId)
        }
    private val model by lazy {
        OpenListViewModel(
            source,
            FakeLastOpenedStore(),
            me,
            FakeHouseholdDetails(),
            work,
        ) { 5_000L }
    }

    @Before
    fun mainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetDispatcher() = Dispatchers.resetMain()

    /** [kind] told of on [listId]. */
    private fun denied(
        kind: DeniedWrite,
        listId: String = "l2",
    ) {
        model // the app's is there from its start: the denials are hot
        items.denials.tryEmit(ItemDenial(listId, "1", kind)) shouldBe true
    }

    private val forgotten = mutableListOf<String>()

    /** [kind] told of on [listId], a change that is [forgotten] once its message was shown. */
    private fun refused(
        kind: DeniedWrite,
        change: String,
        listId: String = "l1",
    ) {
        model
        items.denials.tryEmit(ItemDenial(listId, "1", kind) { forgotten += change }) shouldBe true
    }

    private fun home() = model.homeNotice.value?.notice

    /** The home has shown its message to the end; the next one. */
    private fun next(): OpenListNotice? {
        model.homeNotice.value
            ?.onOver
            ?.invoke()
        return home()
    }

    private fun TestScope.openList(vararg rows: ListItem) {
        items.seed(list(), rows.toList())
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.uiState.collect {} }
        model.open("l1")
    }

    @Test
    fun eachKindOfAListNotOpenIsToldOnceOnTheHomeInTheOrderTheyCame() =
        runTest {
            home() shouldBe null
            denied(DeniedWrite.ItemRemoved)
            denied(DeniedWrite.AccessLost)
            denied(DeniedWrite.ItemRemoved)
            denied(DeniedWrite.ListFull)
            denied(DeniedWrite.AccessLost)
            home() shouldBe OpenListNotice.ItemRemoved
            next() shouldBe OpenListNotice.ListGone
            next() shouldBe OpenListNotice.ItemsNotAdded(1)
            next() shouldBe null
            model.notice.value shouldBe null
        }

    @Test
    fun refusedChangesOfSeveralListsAreCountedInOneMessageAndCountFromOneOnceShown() =
        runTest {
            denied(DeniedWrite.Rejected, "l3")
            home() shouldBe OpenListNotice.ChangesDropped(1)
            denied(DeniedWrite.Rejected)
            denied(DeniedWrite.Rejected)
            home() shouldBe OpenListNotice.ChangesDropped(3)
            next() shouldBe null
            denied(DeniedWrite.Rejected)
            home() shouldBe OpenListNotice.ChangesDropped(1)
        }

    // trace: M2-213 SYNC-02.7
    @Test
    fun changesLostOverARestartWaitTheirTurnAreForgottenOnceShownAndNotToldToTheNextUser() =
        runTest {
            denied(DeniedWrite.ItemRemoved)
            lost.tryEmit(Unit)
            home() shouldBe OpenListNotice.ItemRemoved
            next() to told shouldBe (OpenListNotice.ChangesLost to 0)
            next() to told shouldBe (null to 1)
            lost.tryEmit(Unit)
            home() shouldBe OpenListNotice.ChangesLost
            me.user = null // cut off by a sign-out, whose clear empties the record
            home() shouldBe null
        }

    /** R1-03 of #1496: a start that Android restores is back on the open list, not on the home. */
    @Test
    fun changesLostOverARestartAreToldOnceOnTheOpenListOrTheHomeAfterOtherMessagesAndBeforeAnUndo() =
        runTest {
            openList(ListItem("1", "Milk", false, null, null, "sam", Instant.EPOCH, Instant.EPOCH, "sam"))
            model.remove("1")
            denied(DeniedWrite.Rejected, "l1")
            lost.tryEmit(Unit)
            model.notice.value shouldBe OpenListNotice.ChangesDropped(1)
            model.dismissNotice()
            model.notice.value shouldBe OpenListNotice.ChangesLost
            denied(DeniedWrite.Rejected, "l1") // goes ahead of it, not in its place
            lost.tryEmit(Unit) // found again, as the app came to the front
            model.notice.value shouldBe OpenListNotice.ChangesDropped(1)
            model.dismissNotice()
            model.notice.value to told shouldBe (OpenListNotice.ChangesLost to 0)
            model.dismissNotice()
            model.notice.value.shouldBeInstanceOf<OpenListNotice.Removed>()
            told shouldBe 1
            lost.tryEmit(Unit)
            model.close() // not shown to its end: the home says it, or the list opened next
            model.notice.value to home() shouldBe (null to OpenListNotice.ChangesLost)
            model.open("l1")
            model.dismissNotice()
            home() to told shouldBe (null to 2)
        }

    // trace: M2-213.4.1 SYNC-02.5 SYNC-02.6
    @Test
    fun aRefusedChangeIsForgottenOnceTheHomeHasShownItsMessageToTheEnd() =
        runTest {
            refused(DeniedWrite.Rejected, "a")
            refused(DeniedWrite.ItemRemoved, "b")
            refused(DeniedWrite.Rejected, "c", "l2")
            refused(DeniedWrite.ItemRemoved, "d")
            refused(DeniedWrite.AccessLost, "e")
            refused(DeniedWrite.AccessLost, "f")
            home() to forgotten shouldBe (OpenListNotice.ChangesDropped(2) to emptyList<String>())
            next() to forgotten shouldBe (OpenListNotice.ItemRemoved to listOf("a", "c"))
            next() to forgotten shouldBe (OpenListNotice.ListGone to listOf("a", "c", "b", "d"))
            next() to forgotten.drop(4) shouldBe (null to listOf("e", "f"))
            refused(DeniedWrite.AccessLost, "g") // said already
            model.elsewhere.deletedHere("l2")
            refused(DeniedWrite.AccessLost, "h", "l2") // nothing to say
            home() to forgotten.drop(6) shouldBe (null to listOf("g", "h"))
            refused(DeniedWrite.Rejected, "i")
            val before = model.homeNotice.value
            refused(DeniedWrite.Rejected, "j")
            before?.onOver?.invoke() // it ran out in the background, where the newer one was not shown
            home() to forgotten.drop(8) shouldBe (OpenListNotice.ChangesDropped(2) to listOf("i"))
        }

    // trace: M2-213.4.1 SYNC-02.6
    @Test
    fun aRefusedChangeOfTheOpenListIsForgottenOnceItsMessageWasShownThereOrOnTheHome() =
        runTest {
            openList()
            refused(DeniedWrite.ItemRemoved, "cut off by the next message: the next start tells of it")
            refused(DeniedWrite.Rejected, "a")
            refused(DeniedWrite.Rejected, "b")
            model.dismissNotice(OpenListNotice.ChangesDropped(1)) // another one came as it ended
            model.notice.value to forgotten shouldBe (OpenListNotice.ChangesDropped(2) to emptyList<String>())
            model.dismissNotice()
            forgotten shouldBe listOf("a", "b")
            refused(DeniedWrite.ListFull, "c")
            refused(DeniedWrite.ListFull, "d")
            model.close()
            home() to forgotten.size shouldBe (OpenListNotice.ItemsNotAddedTo(1, "Indkøb") to 2)
            next() to forgotten.drop(2) shouldBe (null to listOf("c", "d"))
        }

    // trace: M2-213.4.1 SYNC-02.4
    @Test
    fun aChangeRefusedAsTheOpenListIsLostIsForgottenWithTheMessageOfThat() =
        runTest {
            openList()
            refused(DeniedWrite.AccessLost, "a")
            refused(DeniedWrite.Rejected, "b")
            model.dismissNotice() // the home still says it
            model.close()
            home() to forgotten.size shouldBe (OpenListNotice.ListGone to 0)
            next() to forgotten shouldBe (null to listOf("a", "b"))
        }

    // trace: M2-213.4.1
    @Test
    fun aMessageCutOffByAnotherOpenForgetsNothing() =
        runTest {
            openList()
            refused(DeniedWrite.ItemRemoved, "a")
            model.open("l1")
            model.dismissNotice()
            model.close()
            home() to forgotten shouldBe (null to emptyList<String>())
        }

    // trace: M2-213.4.1 SYNC-02.5
    @Test
    fun aListWhoseLossWasCutOffIsToldOfAgainAndOneToldOfOrDeletedHereIsNot() =
        runTest {
            model.elsewhere.deletedHere("l2")
            listOf(DeniedWrite.AccessLost, DeniedWrite.Rejected).forEach { late ->
                forgotten.clear()
                openList()
                refused(DeniedWrite.AccessLost, "cut off")
                me.user = me.user.also { me.user = null } // a failed read of the membership gives null too
                refused(DeniedWrite.AccessLost, "a", "l2")
                refused(late, "b")
                home() to forgotten shouldBe (OpenListNotice.ListGone to listOf("a"))
                next()
                refused(DeniedWrite.Rejected, "cut off", "l3")
                me.user = me.user.also { me.user = null }
                refused(late, "c")
                home() to forgotten shouldBe (null to listOf("a", "b", "c"))
            }
        }

    @Test
    fun aMessageThatIsOverLeavesTheNewerOne() =
        runTest {
            openList()
            denied(DeniedWrite.ItemRemoved, "l1")
            denied(DeniedWrite.Rejected, "l1")
            model.dismissNotice(OpenListNotice.ItemRemoved)
            model.notice.value shouldBe OpenListNotice.ChangesDropped(1)
        }

    @Test
    fun aDenialWithNoMessageShowsNothing() =
        runTest {
            listOf(DeniedWrite.Benign, DeniedWrite.Stale, DeniedWrite.Superseded).forEach { denied(it) }
            home() shouldBe null
        }

    @Test
    fun aRefusedChangeOfTheOpenListIsToldThereAndNotOnTheHome() =
        runTest {
            openList()
            denied(DeniedWrite.Rejected, "l1")
            model.notice.value shouldBe OpenListNotice.ChangesDropped(1)
            home() shouldBe null
            denied(DeniedWrite.Rejected) // another list, while this one is open: it waits
            denied(DeniedWrite.ItemRemoved)
            model.notice.value shouldBe OpenListNotice.ChangesDropped(1)
            denied(DeniedWrite.Rejected, "l1")
            model.close() // left before its message was over: the home says both
            home() shouldBe OpenListNotice.ChangesDropped(3)
            next() shouldBe OpenListNotice.ItemRemoved
            next() shouldBe null
        }

    @Test
    fun theLossOfTheListJustLeftIsSaidOnceThoughItsUnsentEditsAreDeniedToo() =
        runTest {
            openList()
            items.seed(list().copy(deleting = true)) // deleted by another member: the screen leaves it
            home() shouldBe OpenListNotice.ListGone
            model.close()
            denied(DeniedWrite.AccessLost, "l1")
            home() shouldBe OpenListNotice.ListGone
            next() shouldBe null
            openList()
            model.elsewhere.deletedHere("l1") // by the user here: its listener has the flag too, and says nothing
            items.seed(list().copy(deleting = true))
            home() shouldBe null
        }

    // trace: M2-330 SYNC-02.6
    @Test
    fun aSharedListLeavesWithoutAMessageOnceItsDeleteIsSentAndWhatIsRefusedBeforeIsSaidOnIt() =
        runTest {
            openList()
            model.elsewhere.deletedHere("l1", open = true)
            items.denials.tryEmit(ItemDenial("l1", null, DeniedWrite.Rejected))
            model.notice.value shouldBe OpenListNotice.ChangesDropped(1) // the list is still open
            items.seed(list().copy(deleting = true))
            home() shouldBe null
        }

    // trace: M2-330 SYNC-02.6
    @Test
    fun aRefusedDeleteOfASharedListToldOfWhileTheListLeavesTheScreenIsSaidOnTheHome() =
        runTest {
            openList()
            model.elsewhere.deletedHere("l1", open = true)
            items.seed(list().copy(deleting = true))
            model.elsewhere.deletedHere("l1") // as the screen leaves it
            items.denials.tryEmit(ItemDenial("l1", null, DeniedWrite.Rejected))
            model.close()
            home() shouldBe OpenListNotice.ChangesDropped(1)
            next() shouldBe null
        }

    // trace: M2-330.1.1 LIST-04.3 SYNC-02.4 SYNC-02.6
    @Test
    fun aDeleteThatLostItsConnectionAfterItsListWasLeftIsSaidOnTheHomeAndALaterLossOfTheListIsToo() =
        runTest {
            openList()
            model.elsewhere.deletedHere("l1")
            model.close()
            model.elsewhere.deleteEnded(DeleteEnded("l1", DeleteEnd.NeedsConnection))
            model.elsewhere.deleteEnded(DeleteEnded("l2", DeleteEnd.NeedsConnection)) // the same: said once
            home() shouldBe OpenListNotice.NeedsConnection
            next() shouldBe null
            denied(DeniedWrite.AccessLost, "l1") // by another member, with a change of this phone
            home() shouldBe OpenListNotice.ListGone
            next() shouldBe null
            model.elsewhere.deletedHere("l1")
            denied(DeniedWrite.Rejected, "l1") // the delete, refused by a change: told of by this alone
            model.elsewhere.deleteEnded(DeleteEnded("l1", DeleteEnd.Kept))
            home() shouldBe OpenListNotice.ChangesDropped(1)
            next() shouldBe null
            denied(DeniedWrite.AccessLost, "l1")
            home() shouldBe OpenListNotice.ListGone
        }

    // trace: M2-335.1.1 SYNC-03.1
    @Test
    fun sharingThatFailedOnListsThatWereLeftIsSaidOnceOnTheHomeUntilEachWasTold() =
        runTest {
            val told = mutableListOf<String>()
            val (first, second) = ShareKind.entries.zip(listOf("l1", "l2")) { kind, id -> SharingFailed(id, kind) }
            model.elsewhere.sharingFailed(listOf(first)) { told += it.listId }
            model.elsewhere.sharingFailed(listOf(first, second)) { told += it.listId }
            home() shouldBe OpenListNotice.SharingFailed
            told shouldBe emptyList()
            next() shouldBe null
            told.toSet() shouldBe setOf("l1", "l2")
        }

    // trace: M2-335.1.1 SYNC-03.1
    @Test
    fun sharingThatFailedIsNotSaidOnceItsListWasTriedAgainOrOpened() =
        runTest {
            model.elsewhere.sharingFailed(listOf(SharingFailed("l1", ShareKind.Stop))) {}
            denied(DeniedWrite.ItemRemoved, "l2")
            model.elsewhere.sharingFailed(emptyList()) {}
            home() shouldBe OpenListNotice.ItemRemoved
            next() shouldBe null
        }

    // trace: M2-335.1.1 SYNC-03.1
    @Test
    fun sharingThatFailedOnAListTheUserDeletedSinceIsNotSaidAndIsOver() =
        runTest {
            val told = mutableListOf<String>()
            val (deleted, kept) = listOf("l1", "l2").map { SharingFailed(it, ShareKind.Stop) }
            model.elsewhere.deletedHere("l1")
            model.elsewhere.sharingFailed(listOf(deleted)) { told += it.listId }
            home() shouldBe null
            told shouldBe listOf("l1")
            model.elsewhere.sharingFailed(listOf(deleted, kept)) { told += it.listId }
            home() shouldBe OpenListNotice.SharingFailed
            next() shouldBe null
            told shouldBe listOf("l1", "l1", "l2")
        }

    // trace: M2-335.1.1 SYNC-03.1
    @Test
    fun sharingThatFailedOnAListThatIsGoneIsNotSaidAfterThatItIsGone() =
        runTest {
            model.elsewhere.lost("l1")
            model.elsewhere.sharingFailed(listOf(SharingFailed("l1", ShareKind.Stop))) {}
            home() shouldBe OpenListNotice.ListGone
            next() shouldBe null
        }

    // trace: M2-324 SYNC-02.6
    @Test
    fun aRefusedDeleteOfAListIsSaidThoughTheUserDeletedItHere() =
        runTest {
            openList()
            model.elsewhere.deletedHere("l1")
            model.close()
            items.denials.tryEmit(ItemDenial("l1", null, DeniedWrite.Rejected))
            home() shouldBe OpenListNotice.ChangesDropped(1)
            next() shouldBe null
        }

    // Online both refusals can come while the list the user deleted is still leaving the screen.
    @Test
    fun aRefusedDeleteToldOfBeforeItsListHasLeftTheScreenIsSaidOnTheHome() =
        runTest {
            openList()
            model.elsewhere.deletedHere("l1")
            items.seed(list().copy(deleting = true))
            items.denials.tryEmit(ItemDenial("l1", null, DeniedWrite.Rejected))
            model.close()
            home() shouldBe OpenListNotice.ChangesDropped(1)
            next() shouldBe null
        }

    /** R1-02 of #1623. */
    @Test
    fun aRefusedTickIsCountedWithTheRefusedDeleteWhileTheListIsLeavingTheScreen() =
        runTest {
            openList()
            model.elsewhere.deletedHere("l1")
            items.seed(list().copy(deleting = true))
            denied(DeniedWrite.Rejected, "l1")
            items.denials.tryEmit(ItemDenial("l1", null, DeniedWrite.Rejected))
            model.close()
            home() shouldBe OpenListNotice.ChangesDropped(2)
            next() shouldBe null
        }

    /** S1-01 of #1623. */
    @Test
    fun aRefusedRenameOfAListOpenedAgainAfterItsRefusedDeleteIsSaidOnTheList() =
        runTest {
            openList()
            model.elsewhere.deletedHere("l1")
            model.close()
            items.denials.tryEmit(ItemDenial("l1", null, DeniedWrite.Rejected))
            next() shouldBe null
            openList()
            items.denials.tryEmit(ItemDenial("l1", null, DeniedWrite.Rejected))
            model.notice.value shouldBe OpenListNotice.ChangesDropped(1)
            home() shouldBe null
        }

    @Test
    fun aLostListIsToldOnceHoweverLateItsOtherChangesAreDeniedUntilItIsOpenAgain() =
        runTest {
            openList()
            denied(DeniedWrite.AccessLost, "l1")
            model.close()
            home() shouldBe OpenListNotice.ListGone
            next() shouldBe null
            denied(DeniedWrite.AccessLost, "l1") // its next change, once the message is over
            home() shouldBe null
            denied(DeniedWrite.AccessLost, "l2") // another list
            home() shouldBe OpenListNotice.ListGone
            next() shouldBe null
            denied(DeniedWrite.AccessLost, "l2")
            home() shouldBe null
            model.open("l1") // shared again, and lost again
            denied(DeniedWrite.AccessLost, "l1")
            home() shouldBe OpenListNotice.ListGone
        }

    @Test
    fun theLossOfTheOpenListAndOfAnotherOneIsOneMessage() =
        runTest {
            openList()
            denied(DeniedWrite.AccessLost, "l2")
            items.seed(list().copy(deleting = true))
            model.close()
            home() shouldBe OpenListNotice.ListGone
            next() shouldBe null
        }

    /** The list is there with a change of it dropped or not, then [ended]; four are told of in all (SYNC-02.6). */
    private fun TestScope.newListRefused(
        ended: OpenList,
        before: Int,
        whileLeft: Int,
    ) {
        val open = MutableStateFlow<OpenList>(OpenList.Open(list(), emptyList())).also { shown = it }
        openList()
        repeat(before) { denied(DeniedWrite.Rejected, "l1") }
        open.value = ended
        model.uiState.value shouldBe OpenListUiState.Gone
        repeat(whileLeft) { denied(DeniedWrite.Rejected, "l1") }
        model.close()
        repeat(CHANGES - before - whileLeft) { denied(DeniedWrite.Rejected, "l1") }
    }

    // trace: M2-128.4.2
    // trace: M2-128.4.2.1
    @Test
    fun aNewListRefusedForGoodSaysHowManyChangesWereLostWhicheverComesFirst() =
        runTest {
            for (before in 0..CHANGES) {
                for (whileLeft in 0..CHANGES - before) {
                    withClue("$before told of before the list is left, $whileLeft while it is") {
                        newListRefused(OpenList.NeverSaved, before, whileLeft)
                        home() shouldBe OpenListNotice.ChangesDropped(CHANGES)
                        model.notice.value shouldBe null
                        next() shouldBe null
                    }
                }
            }
        }

    // trace: M2-128.4.2
    @Test
    fun anOpenListLostForAnotherReasonStillSaysItIsGoneThoughChangesWereDropped() =
        runTest {
            newListRefused(OpenList.AccessLost, before = 2, whileLeft = 2)
            home() shouldBe OpenListNotice.ListGone
            next() shouldBe null
        }

    @Test
    fun theLossOfTheOpenListNotShownBeforeTheSignOutIsNotForTheNextUser() =
        runTest {
            openList()
            items.seed(list().copy(deleting = true))
            model.close()
            me.user = null
            me.user = CurrentUser("eva", null)
            home() shouldBe null
        }

    @Test
    fun aMessageNotShownBeforeTheSignOutIsNotForTheNextUser() =
        runTest {
            denied(DeniedWrite.Rejected)
            me.user = CurrentUser("sam", null) // left the household: still the same user
            home() shouldBe OpenListNotice.ChangesDropped(1)
            me.user = null
            home() shouldBe null
            me.user = CurrentUser("eva", null)
            home() shouldBe null
            denied(DeniedWrite.ItemRemoved)
            home() shouldBe OpenListNotice.ItemRemoved
        }

    private companion object {
        const val CHANGES = 4 // a new list with three items
    }
}
