package dk.bjarkebjarke.tally.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dk.bjarkebjarke.tally.domain.connectivity.ConnectivityUpdates
import dk.bjarkebjarke.tally.domain.connectivity.offlineBanner
import dk.bjarkebjarke.tally.domain.household.CurrentMembership
import dk.bjarkebjarke.tally.domain.household.HouseholdDetails
import dk.bjarkebjarke.tally.domain.list.LastOpenedStore
import dk.bjarkebjarke.tally.domain.list.ListRow
import dk.bjarkebjarke.tally.domain.list.ListRows
import dk.bjarkebjarke.tally.domain.list.ListSort
import dk.bjarkebjarke.tally.domain.list.ListSortStore
import dk.bjarkebjarke.tally.domain.list.Lists
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

/** What the Lists screen shows (LIST-01): nothing until the overview's first value, then the rows. */
sealed interface ListsUiState {
    data object Loading : ListsUiState

    data class Loaded(
        val rows: List<ListRow>,
        val offline: Boolean = false,
        val sort: ListSort = ListSort.LAST_OPENED,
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
        connectivity: ConnectivityUpdates,
        private val sortStore: ListSortStore,
    ) : ViewModel() {
        val uiState: StateFlow<ListsUiState> =
            listsState(lists, lastOpened, me, details, connectivity)
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), ListsUiState.Loading)

        /** The user chose [sort] (LIST-01.6): kept on the device. */
        fun sortBy(sort: ListSort) = sortStore.choice().let { sort }
    }

private const val STOP_TIMEOUT_MS = 5_000L

/**
 * Nothing until the overview's first value (signed out: nothing); then the rows of [ListRows], again at every change of
 * the lists, the household's members, who is signed in, the last-opened times or whether the phone is offline.
 */
@OptIn(ExperimentalCoroutinesApi::class)
private fun listsState(
    lists: Lists,
    lastOpened: LastOpenedStore,
    me: CurrentMembership,
    details: HouseholdDetails,
    connectivity: ConnectivityUpdates,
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
            val offline = offlineBanner(connectivity.updates()).onStart { emit(false) }
            combine(lists.overview(), names, lastOpened.times(), offline) { visible, byUid, opened, off ->
                ListsUiState.Loaded(ListRows.of(visible, opened, user.uid, byUid), off)
            }
        }
    }
