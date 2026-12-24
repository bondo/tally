package dk.bjarkebjarke.tally.openlist

import dk.bjarkebjarke.tally.domain.household.CurrentUser
import dk.bjarkebjarke.tally.domain.list.DeniedWrite
import dk.bjarkebjarke.tally.domain.list.ItemDenial
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.TallyList
import dk.bjarkebjarke.tally.testing.FakeCurrentMembership
import dk.bjarkebjarke.tally.testing.FakeHouseholdDetails
import dk.bjarkebjarke.tally.testing.FakeItems
import dk.bjarkebjarke.tally.testing.FakeLastOpenedStore
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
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

private fun list() = TallyList("l1", ListKind.PLAIN, "Indkøb", "sam", null, Instant.EPOCH, Instant.EPOCH, 0, 0)

/** #964, M2-128: what was lost on a list not open waits, one message per kind, until the home has shown it. */
@OptIn(ExperimentalCoroutinesApi::class)
class HomeNoticeTest {
    private val items = FakeItems("sam")
    private val me = FakeCurrentMembership().apply { user = CurrentUser("sam", "h1") }
    private val lost = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private var told = 0
    private val work = OpenListWork(lost = lost) { told++ }
    private val details = FakeHouseholdDetails()
    private val model by lazy { OpenListViewModel(items, FakeLastOpenedStore(), me, details, work) { 5_000L } }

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

    private fun home() = model.homeNotice.value?.notice

    /** The home has shown its message to the end; the next one. */
    private fun next(): OpenListNotice? {
        model.homeNotice.value
            ?.onOver
            ?.invoke()
        return home()
    }

    private fun TestScope.openList() {
        items.seed(list())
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
            next() shouldBe OpenListNotice.ListFull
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
    fun changesLostOverARestartAreForgottenOnceTheHomeShowedThemAndNotToldToTheNextUser() =
        runTest {
            home() shouldBe null
            lost.tryEmit(Unit)
            home() shouldBe OpenListNotice.ChangesLost
            told shouldBe 0
            next() shouldBe null
            told shouldBe 1
            lost.tryEmit(Unit)
            me.user = null // cut off by a sign-out, whose clear empties the record
            home() shouldBe null
            told shouldBe 1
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
}
