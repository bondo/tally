package dk.bjarkebjarke.tally.account

import android.database.SQLException
import android.os.OperationCanceledException
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dk.bjarkebjarke.tally.AppDispatchers
import dk.bjarkebjarke.tally.domain.connectivity.ConnectionResult
import dk.bjarkebjarke.tally.domain.export.DataExport
import dk.bjarkebjarke.tally.domain.export.ExportFile
import dk.bjarkebjarke.tally.domain.export.ExportFormat
import dk.bjarkebjarke.tally.domain.export.ExportOutcome
import dk.bjarkebjarke.tally.domain.session.SessionState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.OutputStream
import javax.inject.Inject

/** What Account says after an export step; each is shown once. */
enum class ExportMessage { NeedsConnection, Failed, Saved, SaveFailed }

data class ExportUiState(
    /** The JSON or CSV choice is open. */
    val choosing: Boolean = false,
    /** The server read runs. */
    val working: Boolean = false,
    /** Read and serialized: the system file picker is asked for a place to put it. */
    val ready: ExportFile? = null,
    val message: ExportMessage? = null,
)

/**
 * Account's "Export lists" (OQ-38, M2.md L17, M2-28): the choice, the server read, the picker's answer. Leaving
 * Account keeps all of it (Back on the reading dialog cancels the read); a sign-out drops it, so none of it reaches
 * the next account (ADR 0005, M2-180.3).
 */
@HiltViewModel
class ExportViewModel
    @Inject
    constructor(
        private val export: DataExport,
        private val dispatchers: AppDispatchers,
        session: SessionState,
    ) : ViewModel() {
        private val state = MutableStateFlow(ExportUiState())

        /** The file the open picker will receive; not in the state, so a new composition cannot reopen it. */
        private var opened: ExportFile? = null
        private var reading: Job? = null

        /** How often nobody was signed in. From the first time on, an answer for a file no longer held says nothing. */
        private var signOuts = 0
        val uiState: StateFlow<ExportUiState> = state.asStateFlow()

        init {
            // Nobody signed in, by "Sign out" or by Firebase itself: the view model outlives it in its activity.
            viewModelScope.launch { session.signedIn().collect { if (!it) drop() } }
        }

        private fun drop() {
            signOuts++
            opened = null
            reading?.cancel()
            state.value = ExportUiState()
        }

        /** The "Export lists" row: the JSON or CSV choice opens. Nothing happens while a read runs. */
        fun start() = state.update { if (it.working) it else it.copy(choosing = true, message = null) }

        /** Cancel or Back, on the choice or on the read, which then stops: nothing is said and no picker opens. */
        fun cancel() {
            reading?.cancel()
            state.update { it.copy(choosing = false, working = false, ready = null, message = null) }
        }

        /** Reads the lists once (needs a connection); the file is then ready for the picker. */
        fun choose(format: ExportFormat) {
            if (state.value.working) return
            state.update { it.copy(choosing = false, working = true, message = null, ready = null) }
            reading =
                viewModelScope.launch {
                    // Sorting and serializing every list's items is too much for the main thread.
                    val result = withContext(dispatchers.default) { export.prepare(format) }
                    state.update {
                        when (result) {
                            is ConnectionResult.NeedsConnection -> {
                                it.copy(working = false, message = ExportMessage.NeedsConnection)
                            }

                            is ConnectionResult.Done -> {
                                when (val outcome = result.value) {
                                    is ExportOutcome.Failed -> it.copy(working = false, message = ExportMessage.Failed)
                                    is ExportOutcome.Ready -> it.copy(working = false, ready = outcome.file)
                                }
                            }
                        }
                    }
                }
        }

        /** The picker is being opened for the ready file. */
        fun pickerOpened() {
            val file = state.value.ready ?: return
            opened = file
            state.update { it.copy(ready = null) }
        }

        /** No app could open the picker. */
        fun pickerFailed() {
            opened = null
            state.update { it.copy(ready = null, message = ExportMessage.SaveFailed) }
        }

        /** The picker answered: [open] is the file's stream, or null when the user cancelled (nothing is written). */
        fun picked(open: (() -> OutputStream?)?) {
            val file = opened
            opened = null
            if (open == null || (file == null && signOuts > 0)) return
            if (file == null) {
                // The picker made an empty document for a file this view model no longer holds: say it was not saved.
                state.update { it.copy(message = ExportMessage.SaveFailed) }
                return
            }
            val before = signOuts
            viewModelScope.launch {
                val saved = withContext(dispatchers.io) { write(open, file.content) }
                // The write the user asked for ran; after a sign-out its message is not for who sees Account next.
                val message = if (saved) ExportMessage.Saved else ExportMessage.SaveFailed
                if (before == signOuts) state.update { it.copy(message = message) }
            }
        }

        /** A provider can also refuse the file with a runtime exception; each is named, so no other one is hidden. */
        private fun write(
            open: () -> OutputStream?,
            content: String,
        ): Boolean =
            try {
                open()?.use { it.write(content.toByteArray(Charsets.UTF_8)) } != null
            } catch (expected: IOException) {
                false
            } catch (expected: SecurityException) {
                false
            } catch (expected: IllegalArgumentException) {
                false
            } catch (cancelled: CancellationException) {
                throw cancelled // on the JVM an IllegalStateException
            } catch (expected: IllegalStateException) {
                false
            } catch (expected: UnsupportedOperationException) {
                false
            } catch (expected: SQLException) {
                false
            } catch (expected: OperationCanceledException) {
                false // the provider's own cancel, not a coroutine's
            }

        fun messageShown() = state.update { it.copy(message = null) }
    }
