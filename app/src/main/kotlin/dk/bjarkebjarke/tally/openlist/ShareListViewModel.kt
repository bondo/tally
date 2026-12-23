package dk.bjarkebjarke.tally.openlist

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dk.bjarkebjarke.tally.domain.connectivity.ConnectionResult
import dk.bjarkebjarke.tally.domain.connectivity.Connectivity
import dk.bjarkebjarke.tally.domain.connectivity.whenOnline
import dk.bjarkebjarke.tally.domain.list.ListSharing
import dk.bjarkebjarke.tally.domain.list.Lists
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Which change the confirmation asks about: share with the household (VIS-02) or stop sharing (VIS-04). */
enum class ShareKind { Share, Stop }

/** The confirmation's content: the change and the household's name. */
data class ShareAsk(
    val kind: ShareKind,
    val household: String,
)

/** What the screen says once after a confirm that changed nothing (wireframe 33). */
enum class ShareMessage { NeedsConnection, Failed }

data class ShareUiState(
    val ask: ShareAsk? = null,
    val message: ShareMessage? = null,
)

/**
 * The share and stop-sharing confirmations (VIS-02, VIS-04). Confirm needs a connection (OQ-22, SYNC-03): offline
 * nothing is written and the screen says so (wireframe 33).
 */
@HiltViewModel
class ShareListViewModel
    @Inject
    constructor(
        private val lists: Lists,
        private val connectivity: Connectivity,
    ) : ViewModel() {
        private var listId: String? = null
        private val state = MutableStateFlow(ShareUiState())
        val uiState: StateFlow<ShareUiState> = state

        /** Asks to [kind] the list [listId] with the household named [household]. */
        fun open(
            listId: String,
            kind: ShareKind,
            household: String,
        ) {
            this.listId = listId
            state.value = ShareUiState(ShareAsk(kind, household))
        }

        /** Whether the confirmation, if any, is for the list [id]. */
        fun isFor(id: String): Boolean = listId == id

        /** The route of list [id] has left. */
        fun closed(id: String) {
            check(id.isNotEmpty())
        }

        /** Cancel changes nothing. */
        fun cancel() {
            state.value = state.value.copy(ask = null)
        }

        /** Runs the change while online; closes either way, with a message when nothing changed. */
        fun confirm() {
            val id = listId ?: return
            val ask = state.value.ask ?: return
            state.value = ShareUiState()
            viewModelScope.launch {
                val result =
                    connectivity.whenOnline {
                        if (ask.kind == ShareKind.Share) lists.share(id) else lists.stopSharing(id)
                    }
                val message =
                    when {
                        result is ConnectionResult.NeedsConnection -> ShareMessage.NeedsConnection
                        (result as ConnectionResult.Done).value == ListSharing.Done -> null
                        else -> ShareMessage.Failed
                    }
                state.value = state.value.copy(message = message)
            }
        }

        /** The message has been shown. */
        fun messageShown() {
            state.value = state.value.copy(message = null)
        }
    }
