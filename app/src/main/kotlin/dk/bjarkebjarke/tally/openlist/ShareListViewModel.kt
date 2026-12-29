package dk.bjarkebjarke.tally.openlist

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dk.bjarkebjarke.tally.ApplicationScope
import dk.bjarkebjarke.tally.domain.connectivity.ConnectionResult
import dk.bjarkebjarke.tally.domain.connectivity.Connectivity
import dk.bjarkebjarke.tally.domain.connectivity.whenOnline
import dk.bjarkebjarke.tally.domain.list.ListSharing
import dk.bjarkebjarke.tally.domain.list.Lists
import dk.bjarkebjarke.tally.domain.session.SessionState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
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
 * nothing is written and the screen says so (wireframe 33). The change runs in the application scope: it is not queued
 * on the phone (M2-333), so it must outlive an activity that finishes.
 */
@HiltViewModel
class ShareListViewModel
    @Inject
    constructor(
        private val lists: Lists,
        private val connectivity: Connectivity,
        session: SessionState,
        @ApplicationScope private val scope: CoroutineScope,
    ) : ViewModel() {
        private var listId: String? = null
        private var messageList: String? = null

        /** How often each list has closed, so an answer knows whether its list was left meanwhile. */
        private val closes = mutableMapOf<String, Int>()
        private val state = MutableStateFlow(ShareUiState())
        val uiState: StateFlow<ShareUiState> = state

        /** How often nobody was signed in: an answer from before the last time is dropped. */
        private var signOuts = 0

        /** The last change of each list that is on its way. */
        private val sending = mutableMapOf<String, SendingShare>()

        init {
            // Nobody signed in, by the session: the next person sees no question and no message.
            viewModelScope.launch { session.signedIn().collect { if (!it) drop() } }
        }

        private fun drop() {
            signOuts++
            sending.clear() // one that the sign-out did not wait for may never be answered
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

        /**
         * Runs the change while online; closes either way, with a message when nothing changed. The list shows a change
         * only once the server has it: the same one confirmed again till then is not sent, and gets the first's answer.
         */
        fun confirm() {
            val id = listId ?: return
            val ask = state.value.ask ?: return
            state.value = ShareUiState()
            val first = sending[id]?.takeIf { it.kind == ask.kind }
            if (first == null) send(id, SendingShare(ask.kind, moment(id))) else first.confirmed = moment(id)
        }

        /** An answer is for the screen that is there only while this is as it was when its change was confirmed. */
        private fun moment(id: String) = closesOf(id) to signOuts

        private fun send(
            id: String,
            change: SendingShare,
        ) {
            sending[id] = change
            viewModelScope.launch {
                val result =
                    connectivity.whenOnline {
                        scope
                            .async { if (change.kind == ShareKind.Share) lists.share(id) else lists.stopSharing(id) }
                            .await()
                    }
                val message =
                    when (result) {
                        is ConnectionResult.NeedsConnection -> ShareMessage.NeedsConnection
                        is ConnectionResult.Done -> result.value.message()
                    }
                if (sending[id] === change) sending.remove(id)
                if (change.confirmed == moment(id)) {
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

/** NoRoom: the denials tell of it, as of every change of a list that a full phone refused (M2-372.1). */
private fun ListSharing.message(): ShareMessage? =
    when (this) {
        ListSharing.Done, ListSharing.NoRoom -> null
        ListSharing.NoHousehold, ListSharing.ReadOnly, ListSharing.Failed -> ShareMessage.Failed
    }

/** A change on its way to the server; [confirmed]: the moment it was last confirmed. */
private class SendingShare(
    val kind: ShareKind,
    var confirmed: Pair<Int, Int>,
)
