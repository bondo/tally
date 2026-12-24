package dk.bjarkebjarke.tally.home

import dk.bjarkebjarke.tally.domain.list.ListSort
import dk.bjarkebjarke.tally.domain.list.ListTypeFilter

/**
 * What the Lists screen asks of the app: "Create list", a new order choice (LIST-01.6), a retry (M2-152) and the type
 * of list to show (LIST-07).
 */
data class ListsActions(
    val onCreate: () -> Unit,
    val onSort: (ListSort) -> Unit,
    val onRetry: () -> Unit,
    val onShowType: (ListTypeFilter) -> Unit,
)

/** The Lists screen's actions, wired to its two view models. */
internal fun listsActions(
    createList: CreateListViewModel,
    lists: ListsViewModel,
) = ListsActions(createList::open, lists::sortBy, lists::retry, lists::showType)
