package dk.bjarkebjarke.tally.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dk.bjarkebjarke.tally.domain.connectivity.BannerState
import dk.bjarkebjarke.tally.domain.connectivity.BannerUpdates
import dk.bjarkebjarke.tally.domain.household.CurrentMembership
import dk.bjarkebjarke.tally.domain.household.HouseholdDetails
import dk.bjarkebjarke.tally.domain.list.LastOpenedStore
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListRow
import dk.bjarkebjarke.tally.domain.list.ListRows
import dk.bjarkebjarke.tally.domain.list.ListSort
import dk.bjarkebjarke.tally.domain.list.ListSortStore
import dk.bjarkebjarke.tally.domain.list.ListTypeFilter
import dk.bjarkebjarke.tally.domain.list.Lists
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** What the Lists screen shows (LIST-01): nothing until the overview's first value, then the rows. */
sealed interface ListsUiState {
    data object Loading : ListsUiState

    data class Loaded(
        val rows: List<ListRow>,
        val banner: BannerState = BannerState.None,
        val sort: ListSort = ListSort.LAST_OPENED,
        /** The lists could not be read (M2-152): with no [rows] the screen says so and offers a retry. */
        val failed: Boolean = false,
        /** The type shown (LIST-07). */
        val type: ListTypeFilter = ListTypeFilter.ALL,
        /** There are lists, and none is of [type]. */
        val allHidden: Boolean = false,
    ) : ListsUiState
}

/** The Lists screen's state (LIST-01; wireframes 02 and 03). */
@HiltViewModel
class ListsViewModel
    @Inject
    constructor(
        lists: Lists,
        lastOpened: LastOpenedStore,
        me: CurrentMembership,
        details: HouseholdDetails,
        banners: BannerUpdates,
        private val sortStore: ListSortStore,
    ) : ViewModel() {
        private val chosen = MutableStateFlow<ListSort?>(null)

        private val retries = MutableStateFlow(0)

        @OptIn(ExperimentalCoroutinesApi::class)
        val uiState: StateFlow<ListsUiState> =
            retries
                .flatMapLatest {
                    listsState(lists, me, details, banners.updates(), order(lastOpened, sortStore.choice(), chosen))
                }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), ListsUiState.Loading)

        fun showType(filter: ListTypeFilter) = check(filter.stored.isNotEmpty())

        fun listCreated(kind: ListKind) = check(kind.name.isNotEmpty())

        /** Reads the lists again after a failed read: a failed listener says nothing more (M2-152). */
        fun retry() {
            retries.value++
        }

        /** The user chose [sort] (LIST-01.6): kept on the device. */
        fun sortBy(sort: ListSort) {
            chosen.value = sort // at once, also when it cannot be saved
            viewModelScope.launch { sortStore.save(sort) }
        }
    }

private const val STOP_TIMEOUT_MS = 5_000L

/** What orders the rows: the last-opened times (epoch ms by list id) and the chosen [sort]. */
private data class Order(
    val opened: Map<String, Long>,
    val sort: ListSort,
)

/** The stored choice, or the one made on this screen since: it applies at once, also when it is not saved. */
private fun order(
    lastOpened: LastOpenedStore,
    stored: Flow<ListSort>,
    chosen: Flow<ListSort?>,
): Flow<Order> = combine(lastOpened.times(), stored, chosen) { opened, kept, now -> Order(opened, now ?: kept) }

/**
 * Nothing until the overview's first value (signed out: nothing); then the rows of [ListRows], again at every change
 * of the lists, the household's members, who is signed in, the [order] or the banner (offline, or changes waiting).
 */
@OptIn(ExperimentalCoroutinesApi::class)
private fun listsState(
    lists: Lists,
    me: CurrentMembership,
    details: HouseholdDetails,
    banner: Flow<BannerState>,
    order: Flow<Order>,
): Flow<ListsUiState> =
    me.current().flatMapLatest { user ->
        if (user == null) {
            flowOf(ListsUiState.Loading)
        } else {
            val names =
                user.householdId?.let { hid ->
                    details
                        .members(hid)
                        .map { members -> members.orEmpty().associate { it.uid to it.displayName } }
                        .onStart { emit(emptyMap()) } // rows at once (offline, no cached members); names fill in
                } ?: flowOf(emptyMap())
            // No banner until the first report (SYNC-01).
            val shown = banner.onStart { emit(BannerState.None) }
            combine(lists.overview(), names, order, shown) { visible, byUid, (opened, sort), bar ->
                val rows = ListRows.of(visible.orEmpty(), opened, user.uid, byUid, sort)
                ListsUiState.Loaded(rows, bar, sort, failed = visible == null)
            }
        }
    }
