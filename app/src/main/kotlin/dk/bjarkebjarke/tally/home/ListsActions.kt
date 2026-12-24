package dk.bjarkebjarke.tally.home

import dk.bjarkebjarke.tally.domain.list.ListSort

/**
 * What the Lists screen asks of the app: "Create list", a new order choice (LIST-01.6) and a retry (M2-152); and what
 * it tells it: that it shows or no longer shows ([onShown], M3-24.6).
 */
data class ListsActions(
    val onCreate: () -> Unit,
    val onSort: (ListSort) -> Unit,
    val onRetry: () -> Unit,
    val onShown: (Boolean) -> Unit = {},
)
