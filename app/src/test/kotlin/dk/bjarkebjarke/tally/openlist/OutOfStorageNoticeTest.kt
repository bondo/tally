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
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.time.Instant

// trace: M2-375 SYNC-01.6

/** A change the phone had no room for says so, not that it could not be saved: once, however many there were. */
@OptIn(ExperimentalCoroutinesApi::class)
class OutOfStorageNoticeTest {
    private val items = FakeItems("sam")
    private val me = FakeCurrentMembership().apply { user = CurrentUser("sam", "h1") }
    private val model by lazy {
        OpenListViewModel(items, FakeLastOpenedStore(), me, FakeHouseholdDetails(), OpenListWork()) { 5_000L }
    }
    private var told = 0

    @Before
    fun mainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetDispatcher() = Dispatchers.resetMain()

    private fun noRoom(listId: String) {
        model // the app's is there from its start: the denials are hot
        items.denials.tryEmit(ItemDenial.noRoom(listId, "1") { told++ }) shouldBe true
    }

    private fun rejected(listId: String) {
        model
        items.denials.tryEmit(ItemDenial(listId, "1", DeniedWrite.Rejected)) shouldBe true
    }

    private fun openList() {
        items.seed(
            TallyList("l1", ListKind.PLAIN, "Indkøb", "sam", null, Instant.EPOCH, Instant.EPOCH, 0, 0),
            emptyList(),
        )
        model.open("l1")
    }

    private fun home() = model.homeNotice.value?.notice

    private fun homeIsOver() =
        model.homeNotice.value
            ?.onOver
            ?.invoke()

    @Test
    fun twoInARowOnTheOpenListShowOneMessage() =
        runTest {
            openList()
            noRoom("l1")
            noRoom("l1")
            model.notice.value shouldBe OpenListNotice.OutOfStorage
            home() shouldBe null
            model.dismissNotice()
            model.notice.value shouldBe null
            told shouldBe 2
            noRoom("l1") // the next one is told of again
            model.notice.value shouldBe OpenListNotice.OutOfStorage
        }

    @Test
    fun aListThatIsNotOpenIsToldOfOnTheHomeOnceAtATime() =
        runTest {
            noRoom("l2")
            noRoom("l3")
            home() shouldBe OpenListNotice.OutOfStorage
            told shouldBe 0
            homeIsOver()
            home() shouldBe null
            told shouldBe 2
        }

    @Test
    fun aListLeftBeforeItsMessageWasOverIsToldOfOnTheHome() =
        runTest {
            openList()
            noRoom("l1")
            noRoom("l1")
            model.close()
            home() shouldBe OpenListNotice.OutOfStorage
            told shouldBe 0
            homeIsOver()
            home() shouldBe null
            told shouldBe 2
        }

    @Test // a change the server refused is not told of as one the phone had no room for, nor counted with it
    fun aRefusedChangeKeepsTheGeneralMessageAndItsCount() =
        runTest {
            openList()
            noRoom("l1")
            rejected("l1")
            model.notice.value shouldBe OpenListNotice.ChangesDropped(1)
            rejected("l2")
            noRoom("l2")
            rejected("l2")
            home() shouldBe OpenListNotice.ChangesDropped(2)
            homeIsOver()
            home() shouldBe OpenListNotice.OutOfStorage
        }

    @Test // as dropped changes, it does not wait behind the messages that name an item
    fun itGoesAheadOfTheNamedMessagesThatAreNotShowingYet() =
        runTest {
            model
            model.elsewhere.tell(OpenListNotice.ItemRemovedFrom("Mælk", "Indkøb")) {}
            model.elsewhere.tell(OpenListNotice.ItemRemovedFrom("Æg", "Indkøb")) {}
            noRoom("l2")
            homeIsOver()
            home() shouldBe OpenListNotice.OutOfStorage
        }
}
