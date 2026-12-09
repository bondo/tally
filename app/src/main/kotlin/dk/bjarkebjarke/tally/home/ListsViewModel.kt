package dk.bjarkebjarke.tally.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dk.bjarkebjarke.tally.domain.household.CurrentMembership
import dk.bjarkebjarke.tally.domain.household.HouseholdDetails
import dk.bjarkebjarke.tally.domain.list.LastOpenedStore
import dk.bjarkebjarke.tally.domain.list.ListRow
import dk.bjarkebjarke.tally.domain.list.Lists
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/** What the Lists screen shows (LIST-01): nothing until the overview's first value, then the rows. */
sealed interface ListsUiState {
    data object Loading : ListsUiState

    data class Loaded(
        val rows: List<ListRow>,
    ) : ListsUiState
}

/** The Lists screen's state (LIST-01; wireframes 02 and 03). */
@HiltViewModel
class ListsViewModel
    @Inject
    constructor(
        private val lists: Lists,
        private val lastOpened: LastOpenedStore,
        private val me: CurrentMembership,
        private val details: HouseholdDetails,
    ) : ViewModel() {
        private val state = MutableStateFlow<ListsUiState>(ListsUiState.Loading)
        val uiState: StateFlow<ListsUiState> = state.asStateFlow()

        init {
            // Stub: touches every source and shows nothing. The next commit makes the tests pass.
            viewModelScope.launch { state.value = ListsUiState.Loading.also { lastOpened.all() } }
            check(listOf(lists, me, details).isNotEmpty())
        }
    }
