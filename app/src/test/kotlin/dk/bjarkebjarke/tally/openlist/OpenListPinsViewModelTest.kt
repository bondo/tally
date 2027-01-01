package dk.bjarkebjarke.tally.openlist

import dk.bjarkebjarke.tally.domain.household.CurrentUser
import dk.bjarkebjarke.tally.domain.list.DeniedWrite
import dk.bjarkebjarke.tally.domain.list.ItemDenial
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.MAX_PINS
import dk.bjarkebjarke.tally.domain.list.PinnedLists
import dk.bjarkebjarke.tally.domain.list.Pinning
import dk.bjarkebjarke.tally.domain.list.TallyList
import dk.bjarkebjarke.tally.testing.FakeCurrentMembership
import dk.bjarkebjarke.tally.testing.FakeHouseholdDetails
import dk.bjarkebjarke.tally.testing.FakeItems
import dk.bjarkebjarke.tally.testing.FakeLastOpenedStore
import dk.bjarkebjarke.tally.testing.FakePinnedLists
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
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

// trace: M2-197.5 LIST-05.1 LIST-05.2
// trace: M2-197.3 LIST-05.1 LIST-05.2 LIST-05.7 LIST-01.8
// trace: M2-372.1 SYNC-01.7

private fun list(
    id: String,
    schemaVersion: Long? = null,
) = TallyList(
    id,
    ListKind.PLAIN,
    "Indkøb",
    "sam",
    null,
    Instant.EPOCH,
    Instant.EPOCH,
    0,
    0,
    schemaVersion = schemaVersion,
)

/** M2-197.3: Pin and Unpin of the open list, and the message that says what came of it. */
@OptIn(ExperimentalCoroutinesApi::class)
class OpenListPinsViewModelTest {
    private val items = FakeItems("sam")
    private val pins = FakePinnedLists()
    private val me = FakeCurrentMembership().apply { user = CurrentUser("sam", "h1") }

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        items.seed(list("l1"), emptyList())
        items.seed(list("l2"), emptyList())
    }

    @After
    fun resetDispatcher() = Dispatchers.resetMain()

    private fun TestScope.open(
        pinned: PinnedLists = pins,
        id: String = "l1",
    ): OpenListViewModel {
        val model =
            OpenListViewModel(
                items,
                FakeLastOpenedStore(),
                me,
                FakeHouseholdDetails(),
                OpenListWork(pins = pinned),
            ) { 1L }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.uiState.collect {} }
        model.open(id)
        return model
    }

    private fun OpenListViewModel.pinned() = (uiState.value as OpenListUiState.Loaded).pinned

    @Test
    fun theOpenListIsPinnedAndUnpinnedAndSaysWhichItIs() =
        runTest {
            val model = open()
            model.pinned() shouldBe false
            model.setPinned(true)
            model.pinned() shouldBe true
            pins.ids shouldBe setOf("l1")
            model.notice.value shouldBe OpenListNotice.Pinned
            model.setPinned(false)
            model.pinned() shouldBe false
            pins.ids shouldBe emptySet()
            model.notice.value shouldBe OpenListNotice.Unpinned
            model.dismissNotice()
            model.notice.value shouldBe null
        }

    @Test
    fun aListPinnedElsewhereShowsAsPinnedAtOnce() =
        runTest {
            val model = open()
            pins.ids = setOf("l1")
            model.pinned() shouldBe true
            pins.ids = setOf("l2")
            model.pinned() shouldBe false
        }

    @Test
    fun atTheLimitAMessageSaysSoAndNothingChanges() =
        runTest {
            val others = (1..MAX_PINS).map { "other$it" }.toSet()
            pins.ids = others
            val model = open()
            model.setPinned(true)
            model.notice.value shouldBe OpenListNotice.PinsFull
            model.pinned() shouldBe false
            pins.ids shouldBe others
        }

    @Test
    fun aPinThatFailsSaysNothing() =
        runTest {
            val model =
                open(
                    object : PinnedLists by pins {
                        override suspend fun pin(listId: String) = Pinning.Failed
                    },
                )
            model.setPinned(true)
            model.notice.value shouldBe null
            model.pinned() shouldBe false
        }

    @Test
    fun aPinTheFullPhoneRefusedIsToldOfAsThat() =
        runTest {
            val model =
                open(
                    object : PinnedLists by pins {
                        override suspend fun pin(listId: String): Pinning {
                            items.denials.tryEmit(ItemDenial.noRoom(listId, null)) shouldBe true
                            return Pinning.Failed
                        }
                    },
                )
            model.setPinned(true)
            model.notice.value shouldBe OpenListNotice.OutOfStorage
            model.pinned() shouldBe false
        }

    @Test
    fun anUnpinThatFailsSaysNothing() =
        runTest {
            pins.ids = setOf("l1")
            val model =
                open(
                    object : PinnedLists by pins {
                        override suspend fun unpin(listId: String) = Pinning.Failed
                    },
                )
            model.setPinned(false)
            model.notice.value shouldBe null
            model.pinned() shouldBe true
        }

    @Test
    fun aPinMessageOverAPendingUndoGivesTheUndoBack() =
        runTest {
            val milk = ListItem("1", "Milk", false, null, null, "sam", Instant.EPOCH, Instant.EPOCH, "sam")
            items.seed(list("l1"), listOf(milk))
            val model = open()
            model.remove("1")
            model.setPinned(true)
            model.notice.value shouldBe OpenListNotice.Pinned
            model.dismissNotice()
            model.notice.value shouldBe OpenListNotice.Removed(milk)
        }

    @Test
    fun aReadOnlyListCanBePinned() =
        runTest {
            items.seed(list("l1", schemaVersion = 99), emptyList())
            val model = open()
            model.setPinned(true)
            model.pinned() shouldBe true
        }

    @Test
    fun withNoListOpenNothingIsPinned() =
        runTest {
            val model = open()
            model.close()
            model.setPinned(true)
            pins.ids shouldBe emptySet()
        }

    @Test
    fun anAnswerThatComesForAnotherListSaysNothingThere() =
        runTest {
            val answer = CompletableDeferred<Pinning>()
            val model =
                open(
                    object : PinnedLists by pins {
                        override suspend fun pin(listId: String) = answer.await()
                    },
                )
            model.setPinned(true)
            model.open("l2")
            answer.complete(Pinning.Sent)
            model.notice.value shouldBe null
        }

    @Test
    fun thePinMessageNeitherHidesALostChangeNorGoesToTheHome() =
        runTest {
            val model = open()
            items.denials.tryEmit(ItemDenial("l1", null, DeniedWrite.Rejected))
            model.setPinned(true)
            model.notice.value shouldBe OpenListNotice.ChangesDropped(1)
            model.dismissNotice()
            model.setPinned(false)
            model.notice.value shouldBe OpenListNotice.Unpinned
            model.close()
            model.notice.value shouldBe null
            model.homeNotice.value shouldBe null
        }
}
