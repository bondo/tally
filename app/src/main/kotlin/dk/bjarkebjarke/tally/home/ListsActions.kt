package dk.bjarkebjarke.tally.home

import dk.bjarkebjarke.tally.connectivity.WaitAnnouncement
import dk.bjarkebjarke.tally.domain.list.ListSort
import dk.bjarkebjarke.tally.domain.list.ListTypeFilter

/**
 * What the Lists screen asks of the app: "Create list", an order (LIST-01.6), a retry (M2-152), a type (LIST-07); and
 * what it tells it: that it shows or no longer shows ([onShown], M3-24.6). With it goes what the app keeps for the
 * Lists screens to say the waiting icon once ([waitAnnouncement], M2-412.3.1).
 */
data class ListsActions(
    val onCreate: () -> Unit,
    val onSort: (ListSort) -> Unit,
    val onRetry: () -> Unit,
    val onShowType: (ListTypeFilter) -> Unit,
    val onShown: (Boolean) -> Unit,
    val heard: Heard = Heard(),
    val waitAnnouncement: WaitAnnouncement? = null,
)

internal fun listsActions(
    createList: CreateListViewModel,
    lists: ListsViewModel,
    waitAnnouncement: WaitAnnouncement? = null,
) = ListsActions(
    createList::open,
    lists::sortBy,
    lists::retry,
    lists::showType,
    lists::shown,
    lists.heard,
    waitAnnouncement,
)
