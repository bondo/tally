package dk.bjarkebjarke.tally.changelog

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dk.bjarkebjarke.tally.domain.connectivity.ConnectivityUpdates
import dk.bjarkebjarke.tally.domain.list.ChangeLogs
import dk.bjarkebjarke.tally.domain.list.LogAnswer
import dk.bjarkebjarke.tally.domain.list.LogLine
import dk.bjarkebjarke.tally.domain.list.LogRow
import dk.bjarkebjarke.tally.domain.list.LogText
import dk.bjarkebjarke.tally.domain.list.OpenChangeLog
import dk.bjarkebjarke.tally.home.Heard
import dk.bjarkebjarke.tally.whileShown
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.ZoneId

enum class OlderProblem { NeedsConnection, Unread }

sealed interface ChangeLogUiState {
    data object Loading : ChangeLogUiState

    data object NotOnPhone : ChangeLogUiState

    data class Failed(
        val offline: Boolean,
        val retrying: Boolean,
    ) : ChangeLogUiState

    data object ListLost : ChangeLogUiState

    /**
     * [unread]: the lines stay, but the last read of the first page failed, so there may be gaps. [told] numbers the
     * notice of that: TalkBack reads it again when it changes. After a "Show older" that read its page, [firstNew] is
     * the first line it added ([lineKey]) until [focusShown], or [addedNothing] is true (H20).
     */
    data class Shown(
        val text: LogText,
        val offline: Boolean = false,
        val unread: Boolean = false,
        val retrying: Boolean = false,
        val loadingOlder: Boolean = false,
        val problem: OlderProblem? = null,
        val told: Int = 0,
        val firstNew: String? = null,
        val addedNothing: Boolean = false,
    ) : ChangeLogUiState
}

/**
 * The log of changes of one list on the screen (M3.md H20, H22), for as long as it is open. Its state is reset by
 * [close], which the screen calls when it leaves.
 */
class ChangeLogViewModel(
    private val logs: ChangeLogs,
    private val network: ConnectivityUpdates,
) : ViewModel() {
    private val state = MutableStateFlow<ChangeLogUiState>(ChangeLogUiState.Loading)
    val uiState: StateFlow<ChangeLogUiState> = state

    private var session: Session? = null

    private var told = 0 // across logs, so that no notice passes for one already read out

    val heard = Heard()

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
        session?.scope?.cancel()
        session = null
        state.value = ChangeLogUiState.Loading
    }

    fun retry() {
        session?.retry()
    }

    fun showOlder() {
        session?.showOlder()
    }

    fun problemShown() {
        session?.flags?.update { it.copy(problem = null) }
    }

    /** The focus is on [ChangeLogUiState.Shown.firstNew]. */
    fun focusShown() {
        session?.flags?.update { it.copy(firstNew = null) }
    }

    private data class Flags(
        val offline: Boolean = false,
        val answer: LogAnswer? = null,
        val retrying: Boolean = false,
        val loadingOlder: Boolean = false,
        val problem: OlderProblem? = null,
        // Back online, while the first page is read again: a failure still shown is the old one.
        val rereading: Boolean = false,
        val firstNew: String? = null,
        val addedNothing: Boolean = false,
    )

    private inner class Session(
        val listId: String,
        private val log: OpenChangeLog,
    ) {
        val scope =
            CoroutineScope(viewModelScope.coroutineContext + Job(viewModelScope.coroutineContext.job))
        val flags = MutableStateFlow(Flags())

        private val reading = Mutex()
        private var waiting = false
        private var latest: Job? = null

        private var noticed = false
        private var retried = false

        /** The log and the network are followed while the screen collects the state (ADR 0005). */
        fun start() {
            scope.launch {
                state.whileShown {
                    coroutineScope {
                        launch { combine(log.lines, flags, ::shown).collect { state.value = it } }
                        launch { followNetwork() }
                    }
                }
            }
            readFirst()
        }

        /** Back online the first page is read once more. */
        private suspend fun followNetwork() {
            network.updates().distinctUntilChanged().collect { online ->
                // A read may have ended offline while nothing followed the network.
                val missed = flags.value.answer.let { it == LogAnswer.NothingHeld || it == LogAnswer.Gaps }
                val back = online && (flags.value.offline || missed)
                flags.update { it.copy(offline = !online, rereading = back) }
                if (back) readFirst()
            }
        }

        /** Reads the first page; a read already waiting for its turn covers this one. */
        private fun readFirst(): Job {
            latest?.takeIf { waiting }?.let { return it }
            waiting = true
            return scope
                .launch {
                    reading.withLock {
                        waiting = false
                        val answer = log.open()
                        flags.update {
                            // A new read of the first page ends what the last "Show older" said.
                            it.copy(answer = answer, rereading = false, firstNew = null, addedNothing = false)
                        }
                    }
                }.also { latest = it }
        }

        fun retry() {
            if (flags.value.retrying) return
            flags.update { it.copy(retrying = true) }
            scope.launch {
                // Shown for a second at least, so that a tap is always seen (flow.md section 8).
                val seen = launch { delay(RETRY_MIN_MS) }
                // A read on its way is the retry: the button is not off for two of them.
                (latest?.takeIf { it.isActive } ?: readFirst()).join()
                seen.join()
                flags.update { it.copy(retrying = false) }
            }
        }

        fun showOlder() {
            if (flags.value.loadingOlder) return
            flags.update { it.copy(loadingOlder = true, problem = null, firstNew = null, addedNothing = false) }
            scope.launch {
                var firstNew: String? = null
                var addedNothing = false
                val answer =
                    reading.withLock {
                        // Lines with gaps after being offline get no older ones until a read works.
                        val gaps = flags.value.run { answer == LogAnswer.Unread && !offline }
                        if (gaps) return@withLock null
                        val before = lineKeys().toSet()
                        log.older().also { read ->
                            if (read == LogAnswer.Read) {
                                // Older lines come below the ones there were, a newer one of mine above them.
                                val after = lineKeys()
                                firstNew = after.drop(after.indexOfLast { it in before } + 1).firstOrNull()
                                addedNothing = firstNew == null
                            }
                        }
                    }
                flags.update {
                    val lost = if (answer == LogAnswer.ListLost) answer else it.answer
                    it.copy(
                        answer = lost,
                        loadingOlder = false,
                        problem = problem(answer),
                        firstNew = firstNew,
                        addedNothing = addedNothing,
                    )
                }
            }
        }

        /** The lines now given, top to bottom. */
        private suspend fun lineKeys(): List<String> =
            log.lines
                .first()
                ?.rows
                .orEmpty()
                .flatMap { it.lines() }
                .map(::lineKey)

        private fun problem(answer: LogAnswer?) =
            when (answer) {
                LogAnswer.Gaps, LogAnswer.NothingHeld -> OlderProblem.NeedsConnection
                LogAnswer.Unread -> OlderProblem.Unread
                LogAnswer.Read, LogAnswer.ListLost, null -> null
            }

        private fun shown(
            text: LogText?,
            flags: Flags,
        ): ChangeLogUiState {
            val unread = flags.answer == LogAnswer.Unread
            // Never the empty state after a read that failed (LIST-08.12).
            val lines = text?.takeUnless { unread && it.rows.isEmpty() }
            return when {
                flags.answer == LogAnswer.ListLost -> ChangeLogUiState.ListLost
                lines != null -> withLines(lines, flags)
                unread -> ChangeLogUiState.Failed(flags.offline, flags.retrying)
                flags.answer == LogAnswer.NothingHeld -> ChangeLogUiState.NotOnPhone
                else -> ChangeLogUiState.Loading
            }
        }

        private fun withLines(
            text: LogText,
            flags: Flags,
        ): ChangeLogUiState.Shown {
            val unread = flags.answer == LogAnswer.Unread && !flags.offline
            // The notice is numbered as it comes and when a retry fails, so that TalkBack reads it (LIST-08.12).
            val retryFailed = retried && !flags.retrying
            val failed = unread && !flags.rereading
            // While a retry runs, a notice that comes waits for its end, so that one failure has one number.
            val arrives = failed && !noticed && !flags.retrying
            if (arrives || (failed && retryFailed)) told++
            noticed = arrives || (failed && noticed)
            retried = flags.retrying
            return ChangeLogUiState.Shown(
                text,
                offline = flags.offline,
                unread = unread,
                retrying = flags.retrying,
                loadingOlder = flags.loadingOlder,
                problem = flags.problem,
                told = if (unread) told else 0,
                firstNew = flags.firstNew,
                addedNothing = flags.addedNothing,
            )
        }
    }
}

/** What tells a line of the log from the others, also when it joins a run. */
internal fun lineKey(line: LogLine) = "${line.logId}/${line.entryId}"

/** The lines of a row: none for a heading. */
internal fun LogRow.lines(): List<LogLine> =
    when (this) {
        is LogRow.Single -> listOf(line)
        is LogRow.Run -> lines
        is LogRow.Day, is LogRow.OnlyYou -> emptyList()
    }

private const val RETRY_MIN_MS = 1_000L
