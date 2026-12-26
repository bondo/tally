package dk.bjarkebjarke.tally.changelog

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dk.bjarkebjarke.tally.domain.connectivity.ConnectivityUpdates
import dk.bjarkebjarke.tally.domain.list.ChangeLogs
import dk.bjarkebjarke.tally.domain.list.LogAnswer
import dk.bjarkebjarke.tally.domain.list.LogText
import dk.bjarkebjarke.tally.domain.list.OpenChangeLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.ZoneId

/** What "Show older" says when it brings nothing (flow.md 5.2). */
enum class OlderProblem { NeedsConnection, Unread }

/** What the screen of the log of changes shows (LIST-08, wireframes 58 to 71). */
sealed interface ChangeLogUiState {
    data object Loading : ChangeLogUiState

    /** Offline, and the phone holds nothing of this log. */
    data class NotOnPhone(
        val offline: Boolean,
    ) : ChangeLogUiState

    /** The log could not be read and there is no line to show. */
    data class Failed(
        val offline: Boolean,
        val retrying: Boolean,
    ) : ChangeLogUiState

    data object ListLost : ChangeLogUiState

    /** [unread]: the lines stay, but the last read of the first page failed, so there may be gaps. */
    data class Shown(
        val text: LogText,
        val offline: Boolean = false,
        val unread: Boolean = false,
        val retrying: Boolean = false,
        val loadingOlder: Boolean = false,
        val problem: OlderProblem? = null,
    ) : ChangeLogUiState
}

/** The log of changes of one list on the screen (M3.md H20, H22), for as long as it is open. */
class ChangeLogViewModel(
    private val logs: ChangeLogs,
    private val network: ConnectivityUpdates,
) : ViewModel() {
    private val state = MutableStateFlow<ChangeLogUiState>(ChangeLogUiState.Loading)
    val uiState: StateFlow<ChangeLogUiState> = state

    private var session: Session? = null

    /** Opens the log of [listId] and reads its first page; the log already open is left as it is. */
    fun open(
        listId: String,
        zone: ZoneId,
    ) {
        if (session?.listId == listId) return
        close()
        session = Session(listId, logs.open(listId, zone)).also { it.start() }
    }

    /** The log left the screen: the next [open] reads it again. */
    fun close() {
        session
            ?.scope
            ?.coroutineContext
            ?.job
            ?.cancel()
        session = null
        state.value = ChangeLogUiState.Loading
    }

    /** "Try again". */
    fun retry() {
        session?.retry()
    }

    fun showOlder() {
        session?.showOlder()
    }

    fun problemShown() {
        session?.flags?.update { it.copy(problem = null) }
    }

    private data class Flags(
        val offline: Boolean = false,
        /** The last answer to a read of the first page, null before there is one. */
        val answer: LogAnswer? = null,
        val retrying: Boolean = false,
        val loadingOlder: Boolean = false,
        val problem: OlderProblem? = null,
    )

    private inner class Session(
        val listId: String,
        private val log: OpenChangeLog,
    ) {
        val scope =
            CoroutineScope(viewModelScope.coroutineContext + Job(viewModelScope.coroutineContext.job))
        val flags = MutableStateFlow(Flags())

        /** One read of the port at a time. */
        private val reading = Mutex()
        private var waiting = false

        fun start() {
            scope.launch { combine(log.lines, flags, ::shown).collect { state.value = it } }
            scope.launch { reading.withLock { read() } }
            scope.launch { followNetwork() }
        }

        /** Back online the first page is read once more; a read already waiting for its turn covers it. */
        private suspend fun followNetwork() {
            var wasOffline = false
            network.updates().distinctUntilChanged().collect { online ->
                flags.update { it.copy(offline = !online) }
                if (online && wasOffline && !waiting) {
                    waiting = true
                    scope.launch {
                        reading.withLock {
                            waiting = false
                            read()
                        }
                    }
                }
                wasOffline = !online
            }
        }

        private suspend fun read() {
            val answer = log.open()
            flags.update { it.copy(answer = answer) }
        }

        fun retry() {
            if (flags.value.retrying) return
            flags.update { it.copy(retrying = true) }
            scope.launch {
                // Shown for a second at least, so that a tap is always seen (flow.md section 8).
                val seen = launch { delay(RETRY_MIN_MS) }
                reading.withLock { read() }
                seen.join()
                flags.update { it.copy(retrying = false) }
            }
        }

        fun showOlder() {
            if (flags.value.loadingOlder) return
            flags.update { it.copy(loadingOlder = true, problem = null) }
            scope.launch {
                val answer = reading.withLock { log.older() }
                flags.update {
                    val lost = if (answer == LogAnswer.ListLost) answer else it.answer
                    it.copy(answer = lost, loadingOlder = false, problem = problem(answer))
                }
            }
        }

        private fun problem(answer: LogAnswer) =
            when (answer) {
                LogAnswer.Gaps, LogAnswer.NothingHeld -> OlderProblem.NeedsConnection
                LogAnswer.Unread -> OlderProblem.Unread
                LogAnswer.Read, LogAnswer.ListLost -> null
            }

        private fun shown(
            text: LogText?,
            flags: Flags,
        ): ChangeLogUiState {
            val unread = flags.answer == LogAnswer.Unread
            // Never the empty state after a read that failed (LIST-08.12).
            return when {
                flags.answer == LogAnswer.ListLost -> {
                    ChangeLogUiState.ListLost
                }

                text != null && !(unread && text.rows.isEmpty()) -> {
                    ChangeLogUiState.Shown(
                        text,
                        offline = flags.offline,
                        unread = unread && !flags.offline,
                        retrying = flags.retrying,
                        loadingOlder = flags.loadingOlder,
                        problem = flags.problem,
                    )
                }

                unread -> {
                    ChangeLogUiState.Failed(flags.offline, flags.retrying)
                }

                flags.answer == LogAnswer.NothingHeld -> {
                    ChangeLogUiState.NotOnPhone(flags.offline)
                }

                else -> {
                    ChangeLogUiState.Loading
                }
            }
        }
    }
}

private const val RETRY_MIN_MS = 1_000L
