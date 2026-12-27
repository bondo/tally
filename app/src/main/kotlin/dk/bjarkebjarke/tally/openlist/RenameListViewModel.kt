package dk.bjarkebjarke.tally.openlist

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dk.bjarkebjarke.tally.domain.NameError
import dk.bjarkebjarke.tally.domain.list.ListRename
import dk.bjarkebjarke.tally.domain.list.Lists
import dk.bjarkebjarke.tally.domain.session.SessionState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/** The rename-list dialog's input (LIST-03; wireframe 04, name only). */
data class RenameDraft(
    val name: String,
    val error: NameError?,
)

/** The controls of the rename-list dialog. */
data class RenameListActions(
    val onName: (String) -> Unit,
    val onRename: () -> Unit,
    val onCancel: () -> Unit,
)

/**
 * The rename-list dialog's state (LIST-03); null while closed. The draft lives here, so it survives a rotation, and in
 * [SavedStateHandle], so it survives process death (#866).
 */
@HiltViewModel
class RenameListViewModel
    @Inject
    constructor(
        private val lists: Lists,
        session: SessionState,
        private val savedState: SavedStateHandle,
    ) : ViewModel() {
        private var listId: String? = savedState[LIST_KEY]
        private val state =
            MutableStateFlow(savedState.get<String>(NAME_KEY)?.let { RenameDraft(it, null) })
        val uiState: StateFlow<RenameDraft?> = state

        init {
            viewModelScope.launch {
                state.collect {
                    if (it == null) {
                        savedState.remove<String>(LIST_KEY)
                        savedState.remove<String>(NAME_KEY)
                    } else {
                        savedState[NAME_KEY] = it.name
                    }
                }
            }
            // Signed out (the view model outlives it): the next person does not see what was typed.
            viewModelScope.launch { session.signedIn().collect { if (!it) cancel() } }
        }

        /** Opens with the list's current name; an open dialog for the same list keeps what was typed. */
        fun open(
            listId: String,
            currentName: String,
        ) {
            // A draft for another list is dropped: it must not reappear over this one (R1-01).
            val same = this.listId == listId
            this.listId = listId
            savedState[LIST_KEY] = listId
            state.update { if (same) it ?: RenameDraft(currentName, null) else RenameDraft(currentName, null) }
        }

        /** Whether the draft, if any, is for the list [id]. */
        fun isFor(id: String): Boolean = listId == id

        fun nameChanged(name: String) {
            state.update { it?.copy(name = name, error = null) }
        }

        fun cancel() {
            state.value = null
        }

        /** The list [id] closed: its dialog goes with it; another list's stays. */
        fun closed(id: String) {
            if (isFor(id)) cancel()
        }

        /**
         * Renames the list; on success the dialog closes. An invalid name keeps it open with the field error and the
         * old name (LIST-03.2); a list that is not visible any more changes nothing.
         */
        fun rename() {
            val id = listId ?: return
            val name = state.value?.name ?: return
            viewModelScope.launch {
                when (val result = lists.rename(id, name)) {
                    // NoRoom: the message behind the dialog says so (M2-372)
                    ListRename.Renamed, ListRename.NoRoom -> state.value = null

                    is ListRename.InvalidName -> state.update { it?.copy(error = result.error) }

                    ListRename.Failed, ListRename.ReadOnly -> Unit
                }
            }
        }

        private companion object {
            const val LIST_KEY = "list"
            const val NAME_KEY = "name"
        }
    }
