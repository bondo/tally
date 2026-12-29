package dk.bjarkebjarke.tally.openlist

import dk.bjarkebjarke.tally.domain.household.CurrentUser
import dk.bjarkebjarke.tally.domain.list.ArchivedLists
import dk.bjarkebjarke.tally.domain.list.Archiving
import dk.bjarkebjarke.tally.domain.list.DeniedWrite
import dk.bjarkebjarke.tally.domain.list.ItemDenial
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.MAX_ARCHIVED
import dk.bjarkebjarke.tally.domain.list.TallyList
import dk.bjarkebjarke.tally.testing.FakeArchivedLists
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

// trace: M2-199.3.3 LIST-06.1 LIST-06.4 LIST-06.6 LIST-01.8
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

/** M2-199.3.3: Archive and Bring back of the open list, and what says what came of them. */
@OptIn(ExperimentalCoroutinesApi::class)
class OpenListArchiveViewModelTest {
    private val items = FakeItems("sam")
    private val pins = FakePinnedLists()
    private val archive = FakeArchivedLists(pins = pins)
    private val me = FakeCurrentMembership().apply { user = CurrentUser("sam", "h1") }

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        items.seed(list("l1"), emptyList())
        items.seed(list("l2"), emptyList())
    }

    @After
    fun resetDispatcher() = Dispatchers.resetMain()

    private fun TestScope.open(archived: ArchivedLists = archive): OpenListViewModel {
        val model =
            OpenListViewModel(
                items,
                FakeLastOpenedStore(),
                me,
                FakeHouseholdDetails(),
                OpenListWork(pins = pins, archive = archived),
            ) { 1L }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.uiState.collect {} }
        model.open("l1")
        return model
    }

    private fun OpenListViewModel.archived() = (uiState.value as OpenListUiState.Loaded).archived

    @Test
    fun anArchivedListIsLeftAndTheHomeSaysWhereItIs() =
        runTest {
            pins.ids = setOf("l1")
            val model = open()
            model.setArchived(true)
            archive.ids shouldBe setOf("l1")
            pins.ids shouldBe emptySet()
            model.uiState.value shouldBe OpenListUiState.Archived
            model.close()
            model.homeNotice.value?.notice shouldBe OpenListNotice.ListArchived("l1", "Indkøb")
            model.notice.value shouldBe null
        }

    @Test
    fun anArchivedListOpenedAgainIsShownAsArchived() =
        runTest {
            val model = open()
            model.setArchived(true)
            model.close()
            model.open("l1")
            model.archived() shouldBe true
        }

    @Test
    fun aListArchivedElsewhereShowsAsArchivedAndStaysOpen() =
        runTest {
            val model = open()
            model.archived() shouldBe false
            archive.ids = setOf("l1")
            model.archived() shouldBe true
            archive.ids = setOf("l2")
            model.archived() shouldBe false
        }

    @Test
    fun aListBroughtBackStaysOpenNotPinnedAndSaysSo() =
        runTest {
            archive.ids = setOf("l1")
            pins.ids = setOf("l1")
            val model = open()
            model.setArchived(false)
            model.archived() shouldBe false
            (model.uiState.value as OpenListUiState.Loaded).pinned shouldBe false
            archive.ids shouldBe emptySet()
            model.notice.value shouldBe OpenListNotice.BroughtBack
            model.homeNotice.value shouldBe null
            model.close()
            model.homeNotice.value shouldBe null
        }

    @Test
    fun atTheLimitAMessageSaysSoAndTheListStaysOpen() =
        runTest {
            val others = (1..MAX_ARCHIVED).map { "other$it" }.toSet()
            archive.ids = others
            val model = open()
            model.setArchived(true)
            model.notice.value shouldBe OpenListNotice.ArchiveFull
            model.archived() shouldBe false
            model.homeNotice.value shouldBe null
            archive.ids shouldBe others
        }

    @Test
    fun anArchiveOrBringBackThatFailsSaysNothing() =
        runTest {
            val failing =
                object : ArchivedLists by archive {
                    override suspend fun archive(listId: String) = Archiving.Failed

                    override suspend fun unarchive(listId: String) = Archiving.Failed
                }
            val model = open(failing)
            model.setArchived(true)
            model.setArchived(false)
            model.notice.value shouldBe null
            model.homeNotice.value shouldBe null
            model.archived() shouldBe false
        }

    @Test
    fun anArchiveTheFullPhoneRefusedIsToldOfAsThatAndTheListStaysOpen() =
        runTest {
            val full =
                object : ArchivedLists by archive {
                    override suspend fun archive(listId: String): Archiving {
                        items.denials.tryEmit(ItemDenial.noRoom(listId, null)) shouldBe true
                        return Archiving.Failed
                    }
                }
            val model = open(full)
            model.setArchived(true)
            model.notice.value shouldBe OpenListNotice.OutOfStorage
            model.archived() shouldBe false
            model.homeNotice.value shouldBe null
        }

    @Test
    fun aReadOnlyListCanBeArchived() =
        runTest {
            items.seed(list("l1", schemaVersion = 99), emptyList())
            val model = open()
            model.setArchived(true)
            archive.ids shouldBe setOf("l1")
        }

    @Test
    fun withNoListOpenNothingIsArchived() =
        runTest {
            val model = open()
            model.close()
            model.setArchived(true)
            archive.ids shouldBe emptySet()
        }

    @Test
    fun anArchiveAnsweredAfterAnotherListWasOpenedLeavesThatOne() =
        runTest {
            val answer = CompletableDeferred<Archiving>()
            val model =
                open(
                    object : ArchivedLists by archive {
                        override suspend fun archive(listId: String) = answer.await()
                    },
                )
            model.setArchived(true)
            model.open("l2")
            answer.complete(Archiving.Sent)
            (model.uiState.value is OpenListUiState.Loaded) shouldBe true
            model.homeNotice.value?.notice shouldBe OpenListNotice.ListArchived("l1", "Indkøb")
        }

    /** LIST-06.4: a list brought back is not said to be archived any more, whether or not that message was seen. */
    @Test
    fun aListBroughtBackTakesItsWaitingMessageWithIt() =
        runTest {
            val model = open()
            model.setArchived(true)
            model.close()
            model.open("l1")
            model.setArchived(false)
            model.close()
            model.homeNotice.value shouldBe null
        }

    @Test
    fun aBringBackLeavesTheMessageOfAnotherListOfTheSameName() =
        runTest {
            val model = open()
            model.setArchived(true)
            model.close()
            archive.ids = archive.ids + "l2"
            model.open("l2")
            model.setArchived(false)
            model.close()
            model.homeNotice.value?.notice shouldBe OpenListNotice.ListArchived("l1", "Indkøb")
        }

    @Test
    fun aBringBackMessageHidesNoLostChange() =
        runTest {
            archive.ids = setOf("l1")
            val model = open()
            items.denials.tryEmit(ItemDenial("l1", null, DeniedWrite.Rejected))
            model.setArchived(false)
            model.notice.value shouldBe OpenListNotice.ChangesDropped(1)
        }
}
