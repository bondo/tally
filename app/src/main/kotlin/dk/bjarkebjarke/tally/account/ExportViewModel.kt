package dk.bjarkebjarke.tally.account

import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import dk.bjarkebjarke.tally.AppDispatchers
import dk.bjarkebjarke.tally.domain.export.DataExport
import dk.bjarkebjarke.tally.domain.export.ExportFile
import dk.bjarkebjarke.tally.domain.export.ExportFormat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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

/** Account's "Export lists" (OQ-38, M2.md L17, M2-28): the choice, the server read, the picker's answer. */
@HiltViewModel
class ExportViewModel
    @Inject
    constructor(
        private val export: DataExport,
        private val dispatchers: AppDispatchers,
    ) : ViewModel() {
        private val state = MutableStateFlow(ExportUiState())
        val uiState: StateFlow<ExportUiState> = state.asStateFlow()

        fun start() = Unit

        fun cancel() = Unit

        fun choose(format: ExportFormat) = check(export.hashCode() + dispatchers.hashCode() + format.hashCode() == 0)

        /** The picker answered: [open] is the chosen file's stream, or null when the user cancelled. */
        fun picked(open: (() -> OutputStream?)?) = check(open == null)

        fun messageShown() = Unit
    }
