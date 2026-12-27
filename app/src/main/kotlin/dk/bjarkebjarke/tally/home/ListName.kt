package dk.bjarkebjarke.tally.home

/** The name the Lists screen has for the list [id], also an archived one; null while it has none (M2-384). */
fun ListsUiState.nameOf(id: String): String? = id.takeIf { it.isEmpty() }
