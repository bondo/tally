package dk.bjarkebjarke.tally.openlist

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dk.bjarkebjarke.tally.domain.connectivity.ConnectionResult
import dk.bjarkebjarke.tally.domain.connectivity.Connectivity
import dk.bjarkebjarke.tally.domain.connectivity.whenOnline
import dk.bjarkebjarke.tally.domain.list.ListSharing
import dk.bjarkebjarke.tally.domain.list.Lists
import dk.bjarkebjarke.tally.domain.session.SessionState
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
        session: SessionState,
    ) : ViewModel() {
        private var listId: String? = null
        private var messageList: String? = null

        /** How often each list has closed, so an answer knows whether its list was left meanwhile. */
        private val closes = mutableMapOf<String, Int>()
        private val state = MutableStateFlow(ShareUiState())
        val uiState: StateFlow<ShareUiState> = state

        /** How often nobody was signed in: an answer from before the last time is dropped. */
        private var signOuts = 0

        init {
            // Nobody signed in, by the session: the next person sees no question and no message.
            viewModelScope.launch { session.signedIn().collect { if (!it) drop() } }
        }

        private fun drop() {
            signOuts++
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

        /** The list [id] closed: its confirmation and message go, and an answer that is still to come is dropped. */
        fun closed(id: String) {
            closes[id] = closesOf(id) + 1
            if (isFor(id)) state.value = ShareUiState()
        }

        private fun closesOf(id: String): Int = closes[id] ?: 0

        /**
         * Whether the message, if any, is about the list [id]: a list that was left can still be on screen beside the
         * next one while the animation runs.
         */
        fun messageIsFor(id: String): Boolean = messageList == id

        /** Cancel changes nothing. */
        fun cancel() {
            state.value = state.value.copy(ask = null)
        }

        /** Runs the change while online; closes either way, with a message when nothing changed. */
        fun confirm() {
            val id = listId ?: return
            val ask = state.value.ask ?: return
            state.value = ShareUiState()
            val closesBefore = closesOf(id)
            val asked = signOuts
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
                if (closesOf(id) == closesBefore && asked == signOuts) {
                    messageList = id
                    state.value = state.value.copy(message = message)
                }
            }
        }

        /** The message has been shown. */
        fun messageShown() {
            state.value = state.value.copy(message = null)
        }
    }
