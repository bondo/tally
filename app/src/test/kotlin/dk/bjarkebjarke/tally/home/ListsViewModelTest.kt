package dk.bjarkebjarke.tally.home

import dk.bjarkebjarke.tally.connectivity.DeviceBannerUpdates
import dk.bjarkebjarke.tally.domain.connectivity.BannerState
import dk.bjarkebjarke.tally.domain.connectivity.WAITING_GRACE_MS
import dk.bjarkebjarke.tally.domain.household.CurrentUser
import dk.bjarkebjarke.tally.domain.household.HouseholdMember
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListRow
import dk.bjarkebjarke.tally.domain.list.ListSort
import dk.bjarkebjarke.tally.domain.list.ListTypeFilter
import dk.bjarkebjarke.tally.domain.list.Lists
import dk.bjarkebjarke.tally.domain.list.Progress
import dk.bjarkebjarke.tally.domain.list.Sharing
import dk.bjarkebjarke.tally.domain.list.TallyList
import dk.bjarkebjarke.tally.domain.start.EmailVerification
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
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.time.Instant

// trace: M2-29 LIST-01.1 LIST-01.2
// trace: M2-96 LIST-01.7
// trace: M2-152 LIST-01.3
// trace: M2-198.1 LIST-07.1 LIST-07.2 LIST-07.3 LIST-07.5
// trace: M2-233 LIST-01.1 AUTH-06.2

private const val PAST_GRACE_MS = 5_001L

private fun list(
    id: String,
    by: String,
    shared: String? = null,
    updated: Long = 0,
) = TallyList(id, ListKind.PLAIN, "n$id", by, shared, Instant.EPOCH, Instant.ofEpochSecond(updated), 30, 12)

/** M2-29 (LIST-01): what the Lists view model shows, with fakes. */
@OptIn(ExperimentalCoroutinesApi::class)
class ListsViewModelTest {
    private val lists = FakeLists("sam", "h1")
    private val opened = FakeLastOpenedStore()
    private val me = FakeCurrentMembership().apply { user = CurrentUser("sam", "h1") }
    private val details = FakeHouseholdDetails()
    private val connectivity = FakeConnectivity()
    private val banners = DeviceBannerUpdates(connectivity) { lists.unsent.updates }
    private val sortStore = FakeListSortStore()
    private val email = FakeEmailVerification()

    @Before
    fun mainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetDispatcher() = Dispatchers.resetMain()

    private fun viewModel(
        source: Lists = lists,
        verification: EmailVerification = email,
        shown: Boolean = true, // the Lists screen shows (M3-24.6)
    ) = ListsViewModel(
        source,
        ListViewSources(opened, sortStore, FakePinnedLists(), FakeArchivedLists()),
        ListsAccount(me, verification),
        details,
        banners,
        PartialNoticeSources(FakeHouseholdNotices(), connectivity),
    ).also { if (shown) it.shown(true) }

    private fun TestScope.states(model: ListsViewModel): MutableList<ListsUiState> {
        val seen = mutableListOf<ListsUiState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.uiState.collect { seen += it } }
        return seen
    }

    @Test
    fun listsThatCouldNotBeReadAreNotAnEmptyScreen() =
        runTest {
            lists.unreadable = true
            states(viewModel()).last() shouldBe ListsUiState.Loaded(emptyList(), failed = true)
        }

    @Test
    fun retryReadsTheListsAgain() =
        runTest {
            lists.seed(list("a", "sam"))
            lists.unreadable = true
            val model = viewModel()
            val seen = states(model)
            lists.unreadable = false
            model.retry()
            val last = seen.last() as ListsUiState.Loaded
            last.failed shouldBe false
            last.rows.map { it.id } shouldBe listOf("a")
        }

    @Test
    fun retryThatIsRefusedAgainStaysFailedAndALaterOneReads() =
        runTest {
            lists.seed(list("a", "sam"))
            lists.unreadable = true
            val model = viewModel()
            val seen = states(model)
            model.retry()
            seen.last() shouldBe ListsUiState.Loaded(emptyList(), failed = true)
            lists.unreadable = false
            model.retry()
            (seen.last() as ListsUiState.Loaded).rows.map { it.id } shouldBe listOf("a")
        }

    @Test
    fun noListsIsALoadedEmptyScreen() =
        runTest {
            states(viewModel()).last() shouldBe ListsUiState.Loaded(emptyList())
        }

    @Test
    fun showsOwnAndSharedListsWithProgressAndTheCreatorsName() =
        runTest {
            lists.seed(list("a", "sam", updated = 1))
            lists.seed(list("b", "anna", "h1", updated = 2))
            details.members.value = listOf(HouseholdMember("sam", "Sam"), HouseholdMember("anna", "Anna"))
            states(viewModel()).last() shouldBe
                ListsUiState.Loaded(
                    listOf(
                        ListRow("b", "nb", Progress(12, 30), Sharing.Shared("Anna")),
                        ListRow("a", "na", Progress(12, 30), Sharing.Private),
                    ),
                )
        }

    @Test
    fun theLastOpenedListIsFirst() =
        runTest {
            lists.seed(list("a", "sam", updated = 1))
            lists.seed(list("b", "sam", updated = 2))
            opened.times = mapOf("a" to 9_000L)
            (states(viewModel()).last() as ListsUiState.Loaded).rows.map { it.id } shouldBe listOf("a", "b")
        }

    @Test
    fun nothingIsShownWhileNobodyIsSignedIn() =
        runTest {
            me.user = null
            states(viewModel()).last() shouldBe ListsUiState.Loading
        }

    @Test
    fun aListOpenedWhileTheScreenIsShownMovesUpAtOnce() =
        runTest {
            lists.seed(list("a", "sam", updated = 1))
            lists.seed(list("b", "sam", updated = 2))
            val seen = states(viewModel())
            (seen.last() as ListsUiState.Loaded).rows.map { it.id } shouldBe listOf("b", "a")
            opened.save("a", 9_000)
            (seen.last() as ListsUiState.Loaded).rows.map { it.id } shouldBe listOf("a", "b")
        }

    @Test
    fun rowsShowWithoutWaitingForTheMembersListener() =
        runTest {
            lists.seed(list("a", "sam", updated = 1))
            details.scriptedMembers.add(emptyFlow())
            states(viewModel()).last() shouldBe
                ListsUiState.Loaded(listOf(ListRow("a", "na", Progress(12, 30), Sharing.Private)))
        }

    @Test
    fun aUserWithoutAHouseholdSeesOwnLists() =
        runTest {
            me.user = CurrentUser("sam", null)
            lists.seed(list("a", "sam", updated = 1))
            states(viewModel()).last() shouldBe
                ListsUiState.Loaded(listOf(ListRow("a", "na", Progress(12, 30), Sharing.Private)))
        }

    @Test
    fun offlineIsOnTheLoadedStateWhileThePhoneIsOffline() =
        runTest {
            val seen = states(viewModel())
            connectivity.online = false
            connectivity.online = true
            seen.filterIsInstance<ListsUiState.Loaded>().map { it.banner }.distinct() shouldBe
                listOf(BannerState.None, BannerState.Offline)
            (seen.last() as ListsUiState.Loaded).banner shouldBe BannerState.None
        }

    // M2-35.1: the bar stays after the network returns while a write is pending, and goes when it is sent.
    @Test
    fun theBarStaysAfterTheNetworkReturnsUntilTheWaitingChangesAreSent() =
        runTest {
            val seen = states(viewModel())
            connectivity.online = false
            lists.create(ListKind.PLAIN, "x") // a write that waits: FakeLists reports it unsent until acknowledged
            advanceTimeBy(WAITING_GRACE_MS + 1)
            connectivity.online = true
            (seen.last() as ListsUiState.Loaded).banner shouldBe BannerState.Waiting
            lists.acknowledge()
            (seen.last() as ListsUiState.Loaded).banner shouldBe BannerState.None
        }

    private fun ids(state: ListsUiState) = (state as ListsUiState.Loaded).rows.map { it.id }

    private fun seedThree() {
        lists.seed(list("a", "sam", updated = 1).copy(name = "Zebra"))
        lists.seed(list("b", "sam", updated = 2).copy(name = "Æble"))
        lists.seed(list("c", "sam", updated = 3).copy(name = "apple"))
    }

    @Test
    fun withNothingStoredTheOrderIsLastOpenedAndTheStateSaysSo() =
        runTest {
            seedThree()
            val state = states(viewModel()).last()
            ids(state) shouldBe listOf("c", "b", "a")
            (state as ListsUiState.Loaded).sort shouldBe ListSort.LAST_OPENED
        }

    @Test
    fun choosingNameSortsByNameAtOnceAndSavesTheChoice() =
        runTest {
            seedThree()
            val model = viewModel()
            val seen = states(model)
            model.sortBy(ListSort.NAME)
            ids(seen.last()) shouldBe listOf("c", "a", "b")
            (seen.last() as ListsUiState.Loaded).sort shouldBe ListSort.NAME
            sortStore.sort shouldBe ListSort.NAME
        }

    @Test
    fun aStoredChoiceOfNameIsUsedByANewViewModelAfterARestart() =
        runTest {
            seedThree()
            sortStore.sort = ListSort.NAME
            ids(states(viewModel()).last()) shouldBe listOf("c", "a", "b")
        }

    @Test
    fun choosingLastOpenedAgainRestoresTheOpenedOrder() =
        runTest {
            seedThree()
            opened.times = mapOf("a" to 9_000L)
            val model = viewModel()
            val seen = states(model)
            model.sortBy(ListSort.NAME)
            model.sortBy(ListSort.LAST_OPENED)
            ids(seen.last()) shouldBe listOf("a", "c", "b")
            sortStore.sort shouldBe ListSort.LAST_OPENED
        }

    @Test
    fun aListOpenedWhileSortedByNameDoesNotMove() =
        runTest {
            seedThree()
            sortStore.sort = ListSort.NAME
            val seen = states(viewModel())
            opened.save("b", 9_000)
            ids(seen.last()) shouldBe listOf("c", "a", "b")
        }

    @Test
    fun aChoiceThatCannotBeSavedStillAppliesForNow() =
        runTest {
            seedThree()
            sortStore.writeFails = true
            val model = viewModel()
            val seen = states(model)
            model.sortBy(ListSort.NAME)
            ids(seen.last()) shouldBe listOf("c", "a", "b")
        }

    /** Two plain lists and one collection, by name: apple, Æble (collection), Zebra. */
    private fun seedTypes() {
        lists.seed(list("a", "sam", updated = 1).copy(name = "Zebra"))
        lists.seed(list("b", "sam", updated = 2).copy(name = "Æble", kind = ListKind.COLLECTION))
        lists.seed(list("c", "sam", updated = 3).copy(name = "apple"))
    }

    private fun loaded(seen: List<ListsUiState>) = seen.last() as ListsUiState.Loaded

    @Test
    fun withNothingStoredAllTypesAreShown() =
        runTest {
            seedTypes()
            val state = loaded(states(viewModel()))
            ids(state) shouldBe listOf("c", "b", "a")
            state.type shouldBe ListTypeFilter.ALL
            state.allHidden shouldBe false
        }

    @Test
    fun choosingATypeShowsOnlyItAtOnceInTheChosenOrderAndSavesIt() =
        runTest {
            seedTypes()
            val model = viewModel()
            val seen = states(model)
            model.sortBy(ListSort.NAME)
            model.showType(ListTypeFilter.PLAIN)
            ids(seen.last()) shouldBe listOf("c", "a")
            loaded(seen).type shouldBe ListTypeFilter.PLAIN
            sortStore.type shouldBe ListTypeFilter.PLAIN
            model.showType(ListTypeFilter.COLLECTION)
            ids(seen.last()) shouldBe listOf("b")
            model.showType(ListTypeFilter.ALL)
            ids(seen.last()) shouldBe listOf("c", "a", "b")
            sortStore.type shouldBe ListTypeFilter.ALL
        }

    @Test
    fun aStoredTypeIsUsedByANewViewModelAfterARestart() =
        runTest {
            seedTypes()
            sortStore.type = ListTypeFilter.COLLECTION
            val state = loaded(states(viewModel()))
            ids(state) shouldBe listOf("b")
            state.type shouldBe ListTypeFilter.COLLECTION
        }

    @Test
    fun aTypeThatCannotBeSavedStillAppliesForNow() =
        runTest {
            seedTypes()
            sortStore.writeFails = true
            val model = viewModel()
            val seen = states(model)
            model.showType(ListTypeFilter.COLLECTION)
            ids(seen.last()) shouldBe listOf("b")
        }

    @Test
    fun aTypeNoListHasHidesEveryListAndSaysSo() =
        runTest {
            seedThree()
            sortStore.type = ListTypeFilter.COLLECTION
            val state = loaded(states(viewModel()))
            state.rows shouldBe emptyList()
            state.allHidden shouldBe true
        }

    @Test
    fun withNoListsAtAllNothingIsHidden() =
        runTest {
            sortStore.type = ListTypeFilter.COLLECTION
            loaded(states(viewModel())).allHidden shouldBe false
        }

    @Test
    fun aFailedReadStaysAFailedReadUnderAFilter() =
        runTest {
            lists.unreadable = true
            sortStore.type = ListTypeFilter.COLLECTION
            val state = loaded(states(viewModel()))
            state.failed shouldBe true
            state.allHidden shouldBe false
        }

    @Test
    fun creatingAListOfAHiddenTypeDropsTheChosenAndTheStoredFilter() =
        runTest {
            seedTypes()
            val model = viewModel()
            val seen = states(model)
            model.showType(ListTypeFilter.COLLECTION)
            lists.create(ListKind.PLAIN, "new")
            model.listCreated(ListKind.PLAIN)
            loaded(seen).type shouldBe ListTypeFilter.ALL
            loaded(seen).rows.size shouldBe 4 // the three seeded and the new one
            sortStore.type shouldBe ListTypeFilter.ALL
        }

    @Test
    fun creatingAListOfAHiddenTypeDropsAFilterThatIsOnlyStored() =
        runTest {
            sortStore.type = ListTypeFilter.COLLECTION
            viewModel().listCreated(ListKind.PLAIN)
            sortStore.type shouldBe ListTypeFilter.ALL
        }

    @Test
    fun creatingAListOfAHiddenTypeDropsAChoiceThatCouldNotBeSaved() =
        runTest {
            seedTypes()
            sortStore.writeFails = true
            val model = viewModel()
            val seen = states(model)
            model.showType(ListTypeFilter.COLLECTION)
            model.listCreated(ListKind.PLAIN)
            loaded(seen).type shouldBe ListTypeFilter.ALL
        }

    @Test
    fun creatingAListTheFilterShowsKeepsTheFilter() =
        runTest {
            seedTypes()
            val model = viewModel()
            val seen = states(model)
            model.showType(ListTypeFilter.COLLECTION)
            model.listCreated(ListKind.COLLECTION)
            loaded(seen).type shouldBe ListTypeFilter.COLLECTION
            sortStore.type shouldBe ListTypeFilter.COLLECTION
        }

    /** M2-233: a new email account is signed in unverified, and the rules refuse its lists until it is verified. */
    private fun seedUnverified() {
        lists.seed(list("a", "sam"))
        lists.unreadable = true
        email.isVerified = false
    }

    private fun verify() {
        lists.unreadable = false
        email.isVerified = true
    }

    private var reads = 0

    /** [lists], counting in [reads] how often the overview is read. */
    private val counted =
        object : Lists by lists {
            override fun overview() = lists.overview().onStart { reads++ }
        }

    @Test
    fun theListsShowWithoutARetryOnceTheEmailIsVerified() =
        runTest {
            seedUnverified()
            val seen = states(viewModel())
            verify()
            val last = loaded(seen)
            last.failed shouldBe false
            ids(last) shouldBe listOf("a")
        }

    @Test
    fun anUnverifiedAccountReadsNoListsAndSaysNoReadFailed() =
        runTest {
            seedUnverified()
            val seen = states(viewModel(counted))
            seen.distinct() shouldBe listOf(ListsUiState.Loading)
            reads shouldBe 0
        }

    @Test
    fun aVerifiedStartReadsTheListsOnce() =
        runTest {
            lists.seed(list("a", "sam"))
            ids(states(viewModel(counted)).last()) shouldBe listOf("a")
            reads shouldBe 1
        }

    @Test
    fun aFailingEmailCheckReadsNoListsAndDoesNotCrash() =
        runTest {
            val failing = EmailVerification { flow { throw IllegalStateException("gate failed") } }
            states(viewModel(counted, failing)).distinct() shouldBe listOf(ListsUiState.Loading)
            reads shouldBe 0
        }

    @Test
    fun aSecondSignUpReadsNoListsUntilItsEmailIsVerified() =
        runTest {
            lists.seed(list("a", "sam"))
            val seen = states(viewModel(counted))
            seedSecondSignUp()
            seen.last() shouldBe ListsUiState.Loading
            reads shouldBe 1
            verify()
            ids(seen.last()) shouldBe listOf("a")
            reads shouldBe 2
        }

    /** The first account signed out and a new one is signed in, unverified, on the same view model. */
    private fun seedSecondSignUp() {
        email.isVerified = false
        lists.unreadable = true
    }

    @Test
    fun aTypeChosenOnReturnAppliesWithoutWaitingForTheEmailCheckAgain() =
        runTest {
            seedTypes()
            var asked = 0
            // As offline with an expired token: asking again takes seconds.
            val slow =
                EmailVerification {
                    flow {
                        if (asked++ > 0) delay(5_000)
                        emitAll(email.verified())
                    }
                }
            val model = viewModel(verification = slow)
            val away = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.uiState.collect {} }
            away.cancel()
            advanceTimeBy(5_001) // past the stop timeout: the screen's sources are dropped
            val seen = states(model)
            model.showType(ListTypeFilter.COLLECTION)
            ids(seen.last()) shouldBe listOf("b")
        }

    // trace: M3-24.6
    private fun TestScope.cover(model: ListsViewModel) {
        model.shown(false)
        advanceTimeBy(PAST_GRACE_MS)
    }

    private fun List<ListsUiState>.latest() = last() as ListsUiState.Loaded

    private fun List<ListsUiState>.ids() = latest().rows.map { it.id }

    private fun seedTwo() {
        lists.seed(list("a", "sam", updated = 2))
        lists.seed(list("b", "anna", "h1", updated = 1))
        details.members.value = listOf(HouseholdMember("sam", "Sam"), HouseholdMember("anna", "Anna"))
    }

    @Test
    fun coveredThereIsNoOverviewNorMemberListenerAndShownAgainThereIsOneOfEach() =
        runTest {
            val model = viewModel(shown = false)
            seedTwo()
            model.shown(true)
            states(model)
            lists.listening shouldBe 1
            details.members.subscriptionCount.value shouldBe 1
            cover(model)
            lists.listening shouldBe 0
            details.members.subscriptionCount.value shouldBe 0
            model.shown(true)
            lists.listening shouldBe 1
            details.members.subscriptionCount.value shouldBe 1
        }

    @Test
    fun aQuickReturnKeepsTheListener() =
        runTest {
            val model = viewModel(shown = false)
            model.shown(true)
            states(model)
            model.shown(false)
            advanceTimeBy(PAST_GRACE_MS - 2)
            lists.listening shouldBe 1
            model.shown(true)
            advanceTimeBy(PAST_GRACE_MS)
            lists.listening shouldBe 1
        }

    @Test
    fun aScreenLeavingAfterTheNextOneShowedKeepsTheListener() =
        runTest {
            val model = viewModel(shown = false)
            model.shown(true) // the home behind a notice
            states(model)
            model.shown(true) // the home itself
            cover(model)
            lists.listening shouldBe 1
        }

    @Test
    fun aStartCollectsBeforeTheHomeReportsAndAttachesOnce() =
        runTest {
            val model = viewModel(shown = false)
            seedTwo()
            states(model)
            advanceTimeBy(1_000)
            model.shown(true)
            advanceTimeBy(PAST_GRACE_MS)
            lists.attaches shouldBe 1
        }

    @Test
    fun neverShownAsWithAListRestoredOpenItListensForTheGraceAndNoLonger() =
        runTest {
            val model = viewModel(shown = false)
            seedTwo()
            val seen = states(model)
            advanceTimeBy(PAST_GRACE_MS)
            lists.listening shouldBe 0
            seen.ids() shouldBe listOf("a", "b") // Back shows rows, and the start knows what is unsent
            seen.latest().stale shouldBe true
        }

    @Test
    fun aListDeletedOnThisPhoneWhileCoveredLeavesTheKeptRows() =
        runTest {
            val model = viewModel(shown = false)
            seedTwo()
            model.shown(true)
            val seen = states(model)
            cover(model)
            model.deletedHere("a")
            seen.ids() shouldBe listOf("b")
        }

    @Test
    fun aListRenamedMeanwhileIsRightOnReturnWithNoLoadingAndNoNamelessRow() =
        runTest {
            val model = viewModel(shown = false)
            seedTwo()
            model.shown(true)
            val seen = states(model)
            cover(model)
            seen.clear()
            lists.rename("a", "Weekend")
            model.shown(true)
            seen.latest().rows.map { it.name } shouldBe listOf("Weekend", "nb")
            seen.latest().stale shouldBe false
            seen shouldNotContain ListsUiState.Loading
            seen.forEach { state ->
                (state as ListsUiState.Loaded).rows.single { it.id == "b" }.sharing shouldBe Sharing.Shared("Anna")
            }
        }

    @Test
    fun coveredTheRowsStillMoveForTheListJustOpenedAndAreMarkedAsOfAnEarlierRead() =
        runTest {
            val model = viewModel(shown = false)
            seedTwo()
            model.shown(true)
            val seen = states(model)
            seen.ids() shouldBe listOf("a", "b")
            cover(model)
            opened.save("b", 9_000)
            seen.ids() shouldBe listOf("b", "a")
            seen.latest().stale shouldBe true
        }

    @Test
    fun aReturnAfterTheScreenWasNotCollectedKeepsTheRowsAndDoesNotListen() =
        runTest {
            val model = viewModel(shown = false)
            seedTwo()
            model.shown(true)
            val first = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.uiState.collect {} }
            cover(model)
            first.cancel()
            advanceTimeBy(PAST_GRACE_MS)
            val seen = states(model)
            lists.listening shouldBe 0
            seen shouldNotContain ListsUiState.Loading
            seen.ids() shouldBe listOf("a", "b")
        }

    @Test
    fun coveredAHouseholdChangeKeepsOnlyTheOwnRowsAndNoLoading() =
        runTest {
            val model = viewModel(shown = false)
            seedTwo()
            model.shown(true)
            val seen = states(model)
            cover(model)
            seen.clear()
            me.user = CurrentUser("sam", null) // left the household
            seen.ids() shouldBe listOf("a")
            seen shouldNotContain ListsUiState.Loading
            lists.listening shouldBe 0
        }

    @Test
    fun coveredSignedOutAndAnotherUserSeeNoneOfTheOldRows() =
        runTest {
            val model = viewModel(shown = false)
            seedTwo()
            model.shown(true)
            val seen = states(model)
            cover(model)
            me.user = null
            seen.last() shouldBe ListsUiState.Loading
            me.user = CurrentUser("eve", null)
            seen.last() shouldBe ListsUiState.Loading
            lists.listening shouldBe 0
        }
}
