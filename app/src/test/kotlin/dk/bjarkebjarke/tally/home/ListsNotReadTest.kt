package dk.bjarkebjarke.tally.home

import dk.bjarkebjarke.tally.connectivity.DeviceBannerUpdates
import dk.bjarkebjarke.tally.domain.household.CurrentUser
import dk.bjarkebjarke.tally.domain.list.ListKind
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

private val MINE = TallyList("a", ListKind.PLAIN, "na", "sam", null, Instant.EPOCH, Instant.EPOCH, 0, 0)

/** M2-336 (LIST-01.16): a phone that has not read any lists does not say that there are none. */
@OptIn(ExperimentalCoroutinesApi::class)
class ListsNotReadTest {
    private val fake = FakeLists("sam")
    private val reads = MutableSharedFlow<ListsOverview?>(replay = 1)
    private val scripted =
        object : Lists by fake {
            override fun overview() = reads
        }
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
                ListsAccount(
                    FakeCurrentMembership().apply { user = CurrentUser("sam", null) },
                    FakeEmailVerification(),
                ),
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
}
