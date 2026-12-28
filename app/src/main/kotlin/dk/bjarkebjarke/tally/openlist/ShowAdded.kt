package dk.bjarkebjarke.tally.openlist

import androidx.lifecycle.viewModelScope
import dk.bjarkebjarke.tally.domain.list.ItemFilter
import kotlinx.coroutines.launch

/** Turns the filter off when it hides the item just added to [listId], ticked if [have] (ITEM-05.9). */
fun OpenListViewModel.showAdded(
    listId: String,
    have: Boolean,
) {
    val hidden = if (have) ItemFilter.MISSING else ItemFilter.HAVE
    viewModelScope.launch {
        // The stored one too: a restored sheet can add before the list is read
        val filter = chosen.value ?: lastOpened.filter(listId)
        if (shows(listId) && filter == hidden) setFilter(ItemFilter.ALL)
    }
}
