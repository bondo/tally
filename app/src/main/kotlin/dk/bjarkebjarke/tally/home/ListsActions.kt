package dk.bjarkebjarke.tally.home

import dk.bjarkebjarke.tally.domain.list.ListSort
import dk.bjarkebjarke.tally.domain.list.ListTypeFilter

/**
 * What the Lists screen asks of the app: "Create list", an order (LIST-01.6), a retry (M2-152), a type (LIST-07); and
 * what it tells it: that it shows or no longer shows ([onShown], M3-24.6).
 */
data class ListsActions(
    val onCreate: () -> Unit,
    val onSort: (ListSort) -> Unit,
    val onRetry: () -> Unit,
    val onShowType: (ListTypeFilter) -> Unit,
    val onShown: (Boolean) -> Unit,
    val heard: Heard = Heard(),
)

internal fun listsActions(
    createList: CreateListViewModel,
    lists: ListsViewModel,
) = ListsActions(createList::open, lists::sortBy, lists::retry, lists::showType, lists::shown, lists.heard)
