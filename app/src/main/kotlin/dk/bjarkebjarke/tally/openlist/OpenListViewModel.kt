package dk.bjarkebjarke.tally.openlist

import androidx.lifecycle.ViewModel
import dk.bjarkebjarke.tally.domain.household.CurrentMembership
import dk.bjarkebjarke.tally.domain.household.HouseholdDetails
import dk.bjarkebjarke.tally.domain.list.Items
import dk.bjarkebjarke.tally.domain.list.LastOpenedStore
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.Progress
import dk.bjarkebjarke.tally.domain.list.Sharing
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** What the open list shows (ITEM-04, ITEM-05). */
sealed interface OpenListUiState {
    data object Loading : OpenListUiState

    data object Gone : OpenListUiState

    data class Loaded(
        val name: String,
        val kind: ListKind,
        val progress: Progress,
        val sharing: Sharing,
        val rows: List<ListItem>,
        val onlyMissing: Boolean,
        val empty: Boolean,
    ) : OpenListUiState
}

/** The open list's state; a stub that shows nothing (M2-31). */
class OpenListViewModel(
    val items: Items,
    val lastOpened: LastOpenedStore,
    val me: CurrentMembership,
    val details: HouseholdDetails,
    val now: () -> Long,
) : ViewModel() {
    val uiState: StateFlow<OpenListUiState> = MutableStateFlow(OpenListUiState.Loading)
    var request: Any? = null

    fun open(listId: String) {
        request = listId
    }

    fun showOnlyMissing(on: Boolean) {
        request = on
    }

    fun setHave(
        itemId: String,
        have: Boolean,
    ) {
        request = itemId to have
    }
}
