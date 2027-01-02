package dk.bjarkebjarke.tally.home

import dk.bjarkebjarke.tally.domain.list.ListRow
import dk.bjarkebjarke.tally.domain.list.Sharing

/** The name the Lists screen has for the list [id], also an archived one (M2-384). Null while
 * it has none, and for a list that its type filter hides. */
fun ListsUiState.nameOf(id: String): String? = rowOf(id)?.name

/** Who the Lists screen shows the list [id] as shared with; null as for [nameOf], and while its rows are stale. */
fun ListsUiState.sharingOf(id: String): Sharing? = rowOf(id)?.sharing.takeIf { this is ListsUiState.Loaded && !stale }

private fun ListsUiState.rowOf(id: String): ListRow? =
    (this as? ListsUiState.Loaded)?.let { lists -> (lists.rows + lists.archived).firstOrNull { it.id == id } }
