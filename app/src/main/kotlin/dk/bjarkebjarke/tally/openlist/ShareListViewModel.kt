package dk.bjarkebjarke.tally.openlist

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dk.bjarkebjarke.tally.domain.connectivity.ConnectionResult
import dk.bjarkebjarke.tally.domain.connectivity.Connectivity
import dk.bjarkebjarke.tally.domain.connectivity.whenOnline
import dk.bjarkebjarke.tally.domain.session.SessionState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Which change the confirmation asks about: share with the household (VIS-02) or stop sharing (VIS-04). */
enum class ShareKind { Share, Stop }

/** The confirmation's content: the change and the household's name. */
data class ShareAsk(
    val kind: ShareKind,
    val household: String,
)

/** The open question, and whether the last confirm needed a connection, which the screen says once (wireframe 33). */
data class ShareUiState(
    val ask: ShareAsk? = null,
    val needsConnection: Boolean = false,
)

/**
 * The share and stop-sharing confirmations (VIS-02, VIS-04). Confirm needs a connection (OQ-22, SYNC-03): offline
 * nothing is sent and the screen says so (wireframe 33). What is on its way, and what failed, is in [changes], as both
 * outlive the activity (M2-335.1). A failure is told on the list's own screen while that is there, else on the home
 * (M2-335.1.1).
 */
@HiltViewModel
class ShareListViewModel
    @Inject
    constructor(
        private val changes: SharingChanges,
        private val connectivity: Connectivity,
        session: SessionState,
    ) : ViewModel() {
        private var listId: String? = null
        private var messageList: String? = null
        private val state = MutableStateFlow(ShareUiState())
        val uiState: StateFlow<ShareUiState> = state

        /** The changes on their way, while which the menu has both off, and those that failed, until [told]. */
        val changing: StateFlow<SharingState> = changes.state

        /** The lists on screen: one that was left can still be there while the animation runs, but is not in this. */
        private val here = MutableStateFlow(emptySet<String>())

        /** The failures of [changing] that the home tells of, not the screen of their list. */
        val failedAway: StateFlow<List<SharingFailed>> =
            combine(changes.state, here) { now, lists -> now.failed.filterNot { it.listId in lists } }
                .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

        init {
            // Nobody signed in, by the session: the next person sees no question and no message.
            viewModelScope.launch { session.signedIn().collect { if (!it) drop() } }
        }

        private fun drop() {
            listId = null
            messageList = null
            state.value = ShareUiState()
        }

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

        /** The list [id] is on screen. */
        fun opened(id: String) = here.update { it + id }

        /** The screen leaves the list [id], which can still fade out: from now on the home tells of a failure. */
        fun left(id: String) = here.update { it - id }

        /** The list [id] closed: its confirmation and message go. */
        fun closed(id: String) {
            left(id)
            if (isFor(id)) state.value = ShareUiState()
        }

        /**
         * Whether the message, if any, is about the list [id]: a list that was left can still be on screen beside the
         * next one while the animation runs.
         */
        fun messageIsFor(id: String): Boolean = messageList == id

        /** Cancel changes nothing. */
        fun cancel() {
            state.value = state.value.copy(ask = null)
        }

        /** Sends the change while online; closes either way, offline with a message. */
        fun confirm() {
            val id = listId ?: return
            val ask = state.value.ask ?: return
            state.value = ShareUiState()
            viewModelScope.launch {
                val sent = connectivity.whenOnline { changes.send(id, ask.kind) }
                if (sent is ConnectionResult.NeedsConnection) {
                    messageList = id
                    state.value = ShareUiState(needsConnection = true)
                }
            }
        }

        /** The message has been shown. */
        fun messageShown() {
            state.value = state.value.copy(needsConnection = false)
        }

        /** The user has been told of [failure], to the end of the message. */
        fun told(failure: SharingFailed) = changes.told(failure)
    }
