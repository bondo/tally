package dk.bjarkebjarke.tally.home

/** Whether this state's rows are kept in their order while a transition runs (M2-92, #956): only rows are held. */
internal fun ListsUiState.holdsItsOrder(): Boolean = this is ListsUiState.Loaded || this is ListsUiState.Loading
