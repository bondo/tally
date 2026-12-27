package dk.bjarkebjarke.tally.home

/** The name the Lists screen has for the list [id], also an archived one (M2-384). Null while
 * it has none, and for a list that its type filter hides. */
fun ListsUiState.nameOf(id: String): String? =
    (this as? ListsUiState.Loaded)?.let { lists -> (lists.rows + lists.archived).firstOrNull { it.id == id }?.name }
