package dk.bjarkebjarke.tally.home

import dk.bjarkebjarke.tally.domain.list.ListSort

/** What the Lists screen asks of the app: "Create list", a new order choice (LIST-01.6) and a retry (M2-152). */
data class ListsActions(
    val onCreate: () -> Unit,
    val onSort: (ListSort) -> Unit,
    val onRetry: () -> Unit,
)
