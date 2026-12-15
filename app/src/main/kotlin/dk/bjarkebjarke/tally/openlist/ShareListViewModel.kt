package dk.bjarkebjarke.tally.openlist

import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import dk.bjarkebjarke.tally.domain.connectivity.Connectivity
import dk.bjarkebjarke.tally.domain.list.Lists
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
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

/** The share and stop-sharing confirmations (VIS-02, VIS-04). */
@HiltViewModel
class ShareListViewModel
    @Inject
    constructor(
        private val lists: Lists,
        private val connectivity: Connectivity,
    ) : ViewModel() {
        private val state = MutableStateFlow(ShareUiState())
        val uiState: StateFlow<ShareUiState> = state

        fun open(
            listId: String,
            kind: ShareKind,
            household: String,
        ) {
            check(listId.isNotEmpty() && lists === lists && connectivity === connectivity)
            state.value = ShareUiState(ShareAsk(kind, household))
        }

        fun isFor(id: String): Boolean = id.isEmpty()

        fun cancel() = Unit

        fun confirm() = Unit

        fun messageShown() = Unit
    }
