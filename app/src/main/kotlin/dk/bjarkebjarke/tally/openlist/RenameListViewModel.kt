package dk.bjarkebjarke.tally.openlist

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dk.bjarkebjarke.tally.domain.NameError
import dk.bjarkebjarke.tally.domain.list.Lists
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/** The rename-list dialog's input (LIST-03; wireframe 04, name only). */
data class RenameDraft(
    val name: String,
    val error: NameError?,
)

/** Stub: behaviour follows in the next commit. */
@HiltViewModel
class RenameListViewModel
    @Inject
    constructor(
        private val lists: Lists,
    ) : ViewModel() {
        private var listId: String? = null
        private val state = MutableStateFlow<RenameDraft?>(null)
        val uiState: StateFlow<RenameDraft?> = state

        fun open(
            listId: String,
            currentName: String,
        ) {
            this.listId = listId
            state.value = RenameDraft(currentName, null)
        }

        fun nameChanged(name: String) {
            state.value = RenameDraft(name, null)
        }

        fun cancel() {
            state.value = null
        }

        /** Stub: writes the name untrimmed-checked nowhere, never closes and shows no error yet. */
        fun rename() {
            val id = listId ?: return
            val name = state.value?.name ?: return
            viewModelScope.launch { lists.rename(id, name) }
        }
    }
