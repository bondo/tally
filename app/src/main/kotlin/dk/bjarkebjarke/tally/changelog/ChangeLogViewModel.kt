package dk.bjarkebjarke.tally.changelog

import androidx.lifecycle.ViewModel
import dk.bjarkebjarke.tally.domain.connectivity.ConnectivityUpdates
import dk.bjarkebjarke.tally.domain.list.ChangeLogs
import dk.bjarkebjarke.tally.domain.list.LogText
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.time.ZoneId

/** What "Show older" says when it brings nothing (flow.md 5.2). */
enum class OlderProblem { NeedsConnection, Unread }

sealed interface ChangeLogUiState {
    data object Loading : ChangeLogUiState

    data class NotOnPhone(
        val offline: Boolean,
    ) : ChangeLogUiState

    data class Failed(
        val offline: Boolean,
        val retrying: Boolean,
    ) : ChangeLogUiState

    data object ListLost : ChangeLogUiState

    data class Shown(
        val text: LogText,
        val offline: Boolean = false,
        val unread: Boolean = false,
        val retrying: Boolean = false,
        val loadingOlder: Boolean = false,
        val problem: OlderProblem? = null,
    ) : ChangeLogUiState
}

class ChangeLogViewModel(
    private val logs: ChangeLogs,
    private val network: ConnectivityUpdates,
) : ViewModel() {
    val uiState: StateFlow<ChangeLogUiState> = MutableStateFlow(ChangeLogUiState.Loading)

    private var held: Any? = null

    fun open(
        listId: String,
        zone: ZoneId,
    ) {
        // A stub: the tests of the next commit fail on it.
        logs.open(listId, zone)
        held = network.updates()
    }

    fun close() = Unit

    fun retry() = Unit

    fun showOlder() = Unit

    fun problemShown() = Unit
}
