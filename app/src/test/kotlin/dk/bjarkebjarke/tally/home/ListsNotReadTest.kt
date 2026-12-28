package dk.bjarkebjarke.tally.home

import dk.bjarkebjarke.tally.connectivity.DeviceBannerUpdates
import dk.bjarkebjarke.tally.domain.household.CurrentUser
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListTypeFilter
import dk.bjarkebjarke.tally.domain.list.Lists
import dk.bjarkebjarke.tally.domain.list.ListsOverview
import dk.bjarkebjarke.tally.domain.list.TallyList
import dk.bjarkebjarke.tally.testing.FakeArchivedLists
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakeCurrentMembership
import dk.bjarkebjarke.tally.testing.FakeEmailVerification
import dk.bjarkebjarke.tally.testing.FakeHouseholdDetails
import dk.bjarkebjarke.tally.testing.FakeHouseholdNotices
import dk.bjarkebjarke.tally.testing.FakeLastOpenedStore
import dk.bjarkebjarke.tally.testing.FakeListSortStore
import dk.bjarkebjarke.tally.testing.FakeLists
import dk.bjarkebjarke.tally.testing.FakePinnedLists
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.time.Instant

// trace: M2-336 LIST-01.3 LIST-01.16 SYNC-01.1

private const val WAIT_MS = 3_000L
private const val AWAY_MS = 6_000L

private val MINE = TallyList("a", ListKind.PLAIN, "na", "sam", null, Instant.EPOCH, Instant.EPOCH, 0, 0)

/** M2-336 (LIST-01.16): a phone that has not read any lists does not say that there are none. */
@OptIn(ExperimentalCoroutinesApi::class)
class ListsNotReadTest {
    private val fake = FakeLists("sam")
    private var reads = MutableSharedFlow<ListsOverview?>(replay = 1)
    private val scripted =
        object : Lists by fake {
            override fun overview() = reads
        }
    private val me = FakeCurrentMembership().apply { user = CurrentUser("sam", null) }
    private val archive = FakeArchivedLists()
    private val connectivity = FakeConnectivity()

    @Before
    fun mainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetDispatcher() = Dispatchers.resetMain()

    private fun TestScope.model(source: Lists = scripted): Pair<ListsViewModel, () -> ListsUiState> {
        val model =
            ListsViewModel(
                source,
                ListViewSources(FakeLastOpenedStore(), FakeListSortStore(), FakePinnedLists(), archive),
                ListsAccount(me, FakeEmailVerification()),
                FakeHouseholdDetails(),
                DeviceBannerUpdates(connectivity) { fake.unsent.updates },
                PartialNoticeSources(FakeHouseholdNotices(), connectivity),
            )
        model.shown(true)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.uiState.collect {} }
        return model to {
            runCurrent()
            model.uiState.value
        }
    }

    private fun copy(vararg lists: TallyList) = reads.tryEmit(ListsOverview(lists.toList(), answered = false))

    private fun server(vararg lists: TallyList) = reads.tryEmit(ListsOverview(lists.toList()))

    /** The household changes, and the read for it says nothing until the test does. */
    private fun move(household: String?) {
        reads = MutableSharedFlow(replay = 1)
        me.user = CurrentUser("sam", household)
    }

    private fun ListsUiState.loaded() = this as ListsUiState.Loaded

    private val notOnPhone = ListsUiState.Loaded(emptyList(), notOnPhone = true)

    @Test
    fun aSilentReadSaysSoAfterAShortWait() =
        runTest {
            val (_, state) = model()
            advanceTimeBy(WAIT_MS - 1)
            state() shouldBe ListsUiState.Loading
            advanceTimeBy(1)
            state() shouldBe notOnPhone
        }

    @Test
    fun anEmptyCopyOfThePhoneIsNotNoListsBeforeTheServerAnswers() =
        runTest {
            val (_, state) = model()
            copy()
            advanceTimeBy(WAIT_MS - 1)
            state() shouldBe ListsUiState.Loading
            advanceTimeBy(1)
            state() shouldBe notOnPhone
        }

    @Test
    fun anAnswerWithinTheWaitNeverShowsTheMessage() =
        runTest {
            val (_, state) = model()
            copy()
            advanceTimeBy(WAIT_MS / 2)
            server()
            state() shouldBe ListsUiState.Loaded(emptyList())
            advanceTimeBy(WAIT_MS)
            state() shouldBe ListsUiState.Loaded(emptyList())
        }

    @Test
    fun theAnswerReplacesTheMessageWithTheListsOrTheEmptyState() =
        runTest {
            val (_, state) = model()
            advanceTimeBy(WAIT_MS)
            state() shouldBe notOnPhone
            server(MINE)
            state().loaded().rows.map { it.id } shouldBe listOf("a")
            state().loaded().notOnPhone shouldBe false
            server()
            state() shouldBe ListsUiState.Loaded(emptyList())
        }

    @Test
    fun onceAnsweredAPhoneThatGoesOfflineStillSaysThereAreNone() =
        runTest {
            val (_, state) = model()
            server()
            copy()
            advanceTimeBy(WAIT_MS)
            state() shouldBe ListsUiState.Loaded(emptyList())
        }

    @Test
    fun listsThePhoneHoldsShowAtOnce() =
        runTest {
            val (_, state) = model()
            copy(MINE)
            state().loaded().rows.map { it.id } shouldBe listOf("a")
            state().loaded().notOnPhone shouldBe false
        }

    @Test
    fun anArchivedListIsAListThePhoneHolds() =
        runTest {
            archive.archive("a")
            val (_, state) = model()
            copy(MINE)
            state().loaded().archived.map { it.id } shouldBe listOf("a")
            state().loaded().notOnPhone shouldBe false
        }

    @Test
    fun aFailedReadStaysAFailureAlsoThroughASilentRetry() =
        runTest {
            fake.unreadable = true
            val (model, state) = model(fake)
            val failed = ListsUiState.Loaded(emptyList(), failed = true)
            advanceTimeBy(WAIT_MS)
            state() shouldBe failed
            fake.silent = true
            model.retry()
            advanceTimeBy(WAIT_MS * 2)
            state() shouldBe failed
        }

    @Test
    fun aListDeletedWithinTheWaitGoesAtOnce() =
        runTest {
            val (_, state) = model()
            copy(MINE)
            state().loaded().rows.map { it.id } shouldBe listOf("a")
            copy()
            state() shouldBe notOnPhone
        }

    @Test
    fun theRowsOfAHouseholdLeftGoAtOnce() =
        runTest {
            me.user = CurrentUser("sam", "h1")
            val (_, state) = model()
            server(MINE.copy(createdBy = "anna", sharedWith = "h1"))
            move(null)
            copy()
            state() shouldBe notOnPhone
        }

    @Test
    fun aSilentReadOfANewHouseholdDoesNotGoOnSayingThereAreNone() =
        runTest {
            val (_, state) = model()
            server()
            move("h1")
            advanceTimeBy(WAIT_MS - 1)
            state() shouldBe ListsUiState.Loaded(emptyList())
            advanceTimeBy(1)
            state() shouldBe notOnPhone
        }

    @Test
    fun aHouseholdJoinedWhileNotShownWaitsForTheServerToo() =
        runTest {
            val (model, state) = model()
            server()
            model.shown(false)
            advanceTimeBy(AWAY_MS)
            move("h1")
            model.shown(true)
            copy()
            advanceTimeBy(WAIT_MS - 1)
            state().loaded().notOnPhone shouldBe false
            advanceTimeBy(1)
            state().loaded().notOnPhone shouldBe true
        }

    @Test
    fun theMessageStaysThroughATimeAway() =
        runTest {
            val (model, state) = model()
            advanceTimeBy(WAIT_MS)
            model.shown(false)
            advanceTimeBy(AWAY_MS)
            state().loaded().notOnPhone shouldBe true
            model.shown(true)
            state().loaded().notOnPhone shouldBe true
        }

    @Test
    fun theRowsOfAHouseholdLeftWhileNotShownGoAtOnce() =
        runTest {
            me.user = CurrentUser("sam", "h1")
            val (model, state) = model()
            server(MINE.copy(createdBy = "anna", sharedWith = "h1"))
            model.shown(false)
            advanceTimeBy(AWAY_MS)
            move(null)
            state().loaded().rows shouldBe emptyList()
            model.shown(true)
            state().loaded().rows shouldBe emptyList()
        }

    @Test
    fun aSilentReadAfterAHouseholdIsLeftEndsInTheMessage() =
        runTest {
            me.user = CurrentUser("sam", "h1")
            val (_, state) = model()
            server(MINE.copy(createdBy = "anna", sharedWith = "h1"))
            move(null)
            advanceTimeBy(WAIT_MS)
            state() shouldBe notOnPhone
        }

    @Test
    fun anArchivedRowOrAHiddenListThatIsGoneGoesAtOnce() =
        runTest {
            val (model, state) = model()
            model.showType(ListTypeFilter.COLLECTION)
            copy(MINE)
            state().loaded().allHidden shouldBe true
            copy()
            state().loaded().notOnPhone shouldBe true
            archive.archive("a")
            // only in the archive, and of the other type: hidden too (M2-394)
            copy(MINE)
            state().loaded().allHidden shouldBe true
            copy()
            state().loaded().notOnPhone shouldBe true
            model.showType(ListTypeFilter.ALL)
            copy(MINE)
            state().loaded().archived.size shouldBe 1
            copy()
            state().loaded().archived shouldBe emptyList()
        }

    @Test
    fun aHalfReadAnswerIsNotTheServersAnswer() =
        runTest {
            val (_, state) = model()
            reads.tryEmit(ListsOverview(listOf(MINE), partial = true))
            copy()
            state().loaded().notOnPhone shouldBe true
        }
}
