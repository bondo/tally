package dk.bjarkebjarke.tally.openlist

import dk.bjarkebjarke.tally.domain.household.CurrentUser
import dk.bjarkebjarke.tally.domain.household.HouseholdMember
import dk.bjarkebjarke.tally.domain.list.ItemFilter
import dk.bjarkebjarke.tally.domain.list.Items
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListSchema
import dk.bjarkebjarke.tally.domain.list.OpenList
import dk.bjarkebjarke.tally.domain.list.Progress
import dk.bjarkebjarke.tally.domain.list.Sharing
import dk.bjarkebjarke.tally.domain.list.TallyList
import dk.bjarkebjarke.tally.testing.FakeCurrentMembership
import dk.bjarkebjarke.tally.testing.FakeHouseholdDetails
import dk.bjarkebjarke.tally.testing.FakeItems
import dk.bjarkebjarke.tally.testing.FakeLastOpenedStore
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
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

// trace: M2-31 ITEM-04.1 ITEM-04.3 ITEM-05.1 ITEM-05.2 ITEM-05.6
// trace: M2-170.1 ITEM-05.6
// trace: M2-34 VIS-04.2 VIS-02.3

private fun list(
    kind: ListKind = ListKind.PLAIN,
    by: String = "sam",
    shared: String? = null,
) = TallyList("l1", kind, "Indkøb", by, shared, Instant.EPOCH, Instant.EPOCH, 0, 0)

private fun item(
    id: String,
    name: String,
    have: Boolean = false,
    year: Int? = null,
    reYear: Int? = null,
) = ListItem(id, name, have, year, reYear, "sam", Instant.ofEpochSecond(id.hashCode().toLong()), Instant.EPOCH, "sam")

/** M2-31 (ITEM-04, ITEM-05): what the open list's view model shows, with fakes. */
@OptIn(ExperimentalCoroutinesApi::class)
class OpenListViewModelTest {
    private val items = FakeItems("sam")
    private val opened = FakeLastOpenedStore()
    private val me = FakeCurrentMembership().apply { user = CurrentUser("sam", "h1") }
    private val details = FakeHouseholdDetails()

    @Before
    fun mainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetDispatcher() = Dispatchers.resetMain()

    private fun viewModel(now: () -> Long = { 5_000L }) = OpenListViewModel(items, opened, me, details, now = now)

    private fun TestScope.states(model: OpenListViewModel): List<OpenListUiState> {
        val seen = mutableListOf<OpenListUiState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.uiState.collect { seen += it } }
        return seen
    }

    private fun TestScope.shown(model: OpenListViewModel) = states(model).last() as OpenListUiState.Loaded

    private fun names(state: OpenListUiState.Loaded) = state.rows.map { it.name }

    // trace: M2-80.3 LIST-01.8
    @Test
    fun aListWithANewerSchemaVersionIsShownReadOnlyAndOthersAreNot() =
        runTest {
            val newer = ListSchema.KNOWN_VERSION + 1L
            items.seed(list().copy(schemaVersion = newer), listOf(item("1", "Brød")))
            val model = viewModel().apply { open("l1") }
            shown(model).readOnly shouldBe true
            items.seed(list().copy(schemaVersion = ListSchema.KNOWN_VERSION.toLong()), listOf(item("1", "Brød")))
            shown(viewModel().apply { open("l1") }).readOnly shouldBe false
            items.seed(list(), listOf(item("1", "Brød")))
            shown(viewModel().apply { open("l1") }).readOnly shouldBe false
        }

    // trace: M2-116
    @Test
    fun aListTheCopyDoesNotHoldIsToldApartFromOneNotAskedForYet() =
        runTest {
            val unread =
                object : Items by items {
                    override fun open(listId: String) = flowOf<OpenList>(OpenList.Loading)
                }
            val model = OpenListViewModel(unread, opened, me, details) { 5_000L }
            val seen = states(model)
            seen.last() shouldBe OpenListUiState.Loading
            model.open("l1")
            seen.last() shouldBe OpenListUiState.NotOnPhone
            model.close()
            seen.last() shouldBe OpenListUiState.Loading
        }

    // trace: M2-116
    @Test
    fun aListAlreadyShownStaysWhenTheCopyNoLongerAnswersWithIt() =
        runTest {
            items.seed(list(), listOf(item("1", "Brød")))
            val answers = MutableSharedFlow<OpenList>(replay = 1)
            answers.emit(items.open("l1").first())
            val forgetful =
                object : Items by items {
                    override fun open(listId: String) = answers
                }
            val model = OpenListViewModel(forgetful, opened, me, details) { 5_000L }
            val seen = states(model)
            model.open("l1")
            answers.emit(OpenList.Loading)
            names(seen.last() as OpenListUiState.Loaded) shouldBe listOf("Brød")
        }

    // trace: M2-116
    @Test
    fun aListAlreadyShownGoesWhenNobodyIsSignedInAnyMore() =
        runTest {
            items.seed(list(), listOf(item("1", "Brød")))
            val model = viewModel()
            val seen = states(model)
            model.open("l1")
            names(seen.last() as OpenListUiState.Loaded) shouldBe listOf("Brød")
            me.user = null
            seen.last() shouldBe OpenListUiState.Loading
        }

    @Test
    fun nothingIsShownBeforeAListIsOpened() = runTest { states(viewModel()).last() shouldBe OpenListUiState.Loading }

    @Test
    fun aPlainListIsSortedByNameWithTheDanishLettersLast() =
        runTest {
            items.seed(list(), listOf(item("1", "Æg"), item("2", "Brød"), item("3", "Smør"), item("4", "Bananer")))
            val model = viewModel().apply { open("l1") }
            names(shown(model)) shouldBe listOf("Bananer", "Brød", "Smør", "Æg")
        }

    @Test
    fun aCollectionIsSortedByReleaseYearWithoutYearLast() =
        runTest {
            items.seed(
                list(ListKind.COLLECTION),
                listOf(item("1", "Star", year = 1985), item("2", "Bell", year = 1984), item("3", "Alien")),
            )
            val model = viewModel().apply { open("l1") }
            names(shown(model)) shouldBe listOf("Bell", "Star", "Alien")
        }

    @Test
    fun progressCountsTheItemsHave() =
        runTest {
            items.seed(list(), listOf(item("1", "a", have = true), item("2", "b"), item("3", "c")))
            val model = viewModel().apply { open("l1") }
            shown(model).progress shouldBe Progress(1, 3)
        }

    @Test
    fun anEmptyListIsLoadedWithNoRows() =
        runTest {
            items.seed(list(ListKind.COLLECTION))
            val state = shown(viewModel().apply { open("l1") })
            state.rows shouldBe emptyList()
            state.empty shouldBe true
            state.kind shouldBe ListKind.COLLECTION
        }

    // trace: M2-170.1 ITEM-05.6
    @Test
    fun eachFilterShowsItsItemsInOrderAndAllShowsEveryOne() =
        runTest {
            items.seed(list(), listOf(item("1", "a", have = true), item("2", "b"), item("3", "c", have = true)))
            val model = viewModel().apply { open("l1") }
            val seen = states(model)

            fun last() = seen.last() as OpenListUiState.Loaded
            model.setFilter(ItemFilter.MISSING)
            names(last()) shouldBe listOf("b")
            last().filter shouldBe ItemFilter.MISSING
            last().progress shouldBe Progress(2, 3) // the whole list, not what is shown
            model.setFilter(ItemFilter.HAVE)
            names(last()) shouldBe listOf("a", "c")
            last().progress shouldBe Progress(2, 3)
            model.setFilter(ItemFilter.ALL)
            names(last()) shouldBe listOf("a", "b", "c")
        }

    // trace: M2-170.1 ITEM-05.6
    @Test
    fun theFilterIsRememberedPerListAlsoByANewViewModel() =
        runTest {
            items.seed(list(), listOf(item("1", "a", have = true), item("2", "b")))
            viewModel().apply {
                open("l1")
                setFilter(ItemFilter.HAVE)
            }
            val again = viewModel().apply { open("l1") }
            val seen = states(again)
            (seen.last() as OpenListUiState.Loaded).filter shouldBe ItemFilter.HAVE
            names(seen.last() as OpenListUiState.Loaded) shouldBe listOf("a")
            // never a moment of the whole list before the stored filter is read
            seen.filterIsInstance<OpenListUiState.Loaded>().map { it.filter }.toSet() shouldBe setOf(ItemFilter.HAVE)
        }

    @Test
    fun anotherListKeepsItsOwnFilter() =
        runTest {
            items.seed(list(), listOf(item("1", "a")))
            opened.filters = mapOf("other" to ItemFilter.HAVE)
            val model = viewModel().apply { open("l1") }
            shown(model).filter shouldBe ItemFilter.ALL
            model.setFilter(ItemFilter.MISSING)
            opened.filters shouldBe mapOf("other" to ItemFilter.HAVE, "l1" to ItemFilter.MISSING)
        }

    // trace: M2-170.1 ITEM-05.6
    @Test
    fun openingAnotherListShowsItsOwnFilterNotTheLastOne() =
        runTest {
            items.seed(list(), listOf(item("1", "a")))
            items.seed(list().copy(id = "l2"), listOf(item("2", "b", have = true)))
            items.seed(list().copy(id = "l3"), listOf(item("3", "c")))
            opened.filters = mapOf("l2" to ItemFilter.HAVE)
            val model = viewModel().apply { open("l1") }
            val seen = states(model)

            fun filter() = (seen.last() as OpenListUiState.Loaded).filter
            model.setFilter(ItemFilter.MISSING)
            model.open("l2")
            filter() shouldBe ItemFilter.HAVE
            model.open("l3")
            filter() shouldBe ItemFilter.ALL
            model.open("l1")
            filter() shouldBe ItemFilter.MISSING
        }

    @Test
    fun aFilterThatCannotBeStoredStillApplies() =
        runTest {
            opened.writeFails = true
            items.seed(list(), listOf(item("1", "a", have = true), item("2", "b")))
            val model = viewModel().apply { open("l1") }
            val seen = states(model)
            model.setFilter(ItemFilter.MISSING)
            names(seen.last() as OpenListUiState.Loaded) shouldBe listOf("b")
        }

    @Test
    fun theLoadedStateAlsoHoldsAllTheItemsWhileTheFilterShowsSome() =
        runTest {
            items.seed(list(), listOf(item("1", "a", have = true), item("2", "b")))
            val model = viewModel().apply { open("l1") }
            val seen = states(model)
            model.setFilter(ItemFilter.MISSING)
            (seen.last() as OpenListUiState.Loaded).let {
                names(it) shouldBe listOf("b")
                it.items.map { item -> item.name }.toSet() shouldBe setOf("a", "b")
            }
        }

    @Test
    fun theFilterShowsNothingWhenEverythingIsHad() =
        runTest {
            items.seed(list(), listOf(item("1", "a", have = true)))
            val model = viewModel().apply { open("l1") }
            val seen = states(model)
            model.setFilter(ItemFilter.MISSING)
            (seen.last() as OpenListUiState.Loaded).let {
                it.rows shouldBe emptyList()
                it.filter shouldBe ItemFilter.MISSING
                it.empty shouldBe false // the list has items; the filter hides them all
            }
        }

    @Test
    fun aTickedItemStaysInPlaceAndTickingAgainUnchecksIt() =
        runTest {
            items.seed(list(), listOf(item("1", "a"), item("2", "b"), item("3", "c")))
            val model = viewModel().apply { open("l1") }
            val seen = states(model)
            model.setHave("2", true)
            (seen.last() as OpenListUiState.Loaded).let {
                names(it) shouldBe listOf("a", "b", "c")
                it.rows.map { row -> row.have } shouldBe listOf(false, true, false)
                it.progress shouldBe Progress(1, 3)
            }
            model.setHave("2", false)
            (seen.last() as OpenListUiState.Loaded).rows.map { it.have } shouldBe listOf(false, false, false)
        }

    @Test
    fun aListSharedByAnotherMemberNamesThem() =
        runTest {
            items.seed(list(by = "anna", shared = "h1"))
            details.members.value = listOf(HouseholdMember("sam", "Sam"), HouseholdMember("anna", "Anna"))
            shown(viewModel().apply { open("l1") }).sharing shouldBe Sharing.Shared("Anna")
        }

    @Test
    fun theHouseholdIsNamedForShareAndTheCreatorIsMine() =
        runTest {
            items.seed(list())
            val state = shown(viewModel().apply { open("l1") })
            state.household shouldBe "Vestergade 12"
            state.mine shouldBe true
        }

    @Test
    fun theRowsShowAtOnceWhileTheHouseholdDocIsNotCached() =
        runTest {
            details.scripted.addLast(flow { awaitCancellation() }) // offline, no cached household doc: nothing emitted
            items.seed(list())
            val state = shown(viewModel().apply { open("l1") })
            state.name shouldBe "Indkøb"
            state.household shouldBe ""
        }

    @Test
    fun inNoHouseholdThereIsNoHouseholdName() =
        runTest {
            me.user = CurrentUser("sam", null)
            items.seed(list())
            shown(viewModel().apply { open("l1") }).household shouldBe null
        }

    @Test
    fun aListSomeoneElseCreatedIsNotMine() =
        runTest {
            items.seed(list(by = "anna", shared = "h1"))
            shown(viewModel().apply { open("l1") }).mine shouldBe false
        }

    @Test
    fun aPrivateListIsPrivateAndCarriesItsNameAndKind() =
        runTest {
            val state = shown(viewModel().apply { open("l1") }.also { items.seed(list()) })
            state.name shouldBe "Indkøb"
            state.kind shouldBe ListKind.PLAIN
            state.sharing shouldBe Sharing.Private
        }

    @Test
    fun aListThatIsGoneIsGone() =
        runTest {
            states(viewModel().apply { open("nope") }).last() shouldBe OpenListUiState.Gone
        }

    @Test
    fun openingAListStoresWhenItWasOpened() =
        runTest {
            items.seed(list())
            states(viewModel { 7_000L }.apply { open("l1") })
            opened.times shouldBe mapOf("l1" to 7_000L)
        }

    @Test
    fun aListThatIsGoneIsNotStamped() =
        runTest {
            states(viewModel { 7_000L }.apply { open("nope") })
            opened.times shouldBe emptyMap()
        }

    @Test
    fun theTimeIsStoredOncePerOpenNotAtEveryChange() =
        runTest {
            items.seed(list(), listOf(item("1", "a")))
            val clock = ArrayDeque(listOf(1L, 2L, 3L))
            val model = viewModel { clock.removeFirst() }.apply { open("l1") }
            states(model)
            model.setHave("1", true)
            opened.times shouldBe mapOf("l1" to 1L)
        }

    /** The route leaves the list: a later open must not start from where this one ended (a Gone one would leave). */
    @Test
    fun closingForgetsTheState() =
        runTest {
            val model = viewModel().apply { open("nope") }
            val seen = states(model)
            seen.last() shouldBe OpenListUiState.Gone
            model.close()
            seen.last() shouldBe OpenListUiState.Loading
        }

    @Test
    fun theModelShowsTheListItWasOpenedWithUntilItIsClosed() =
        runTest {
            val model = viewModel()
            model.shows("l1") shouldBe false
            model.open("l1")
            model.shows("l1") shouldBe true
            model.shows("l2") shouldBe false
            model.close()
            model.shows("l1") shouldBe false
        }
}
