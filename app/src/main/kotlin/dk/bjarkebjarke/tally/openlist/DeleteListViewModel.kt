package dk.bjarkebjarke.tally.openlist

import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import dk.bjarkebjarke.tally.ApplicationScope
import dk.bjarkebjarke.tally.domain.list.Lists
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/** What the delete-list confirmation names (LIST-04; wireframe 11): the list's name and its number of items. */
data class DeleteAsk(
    val name: String,
    val itemCount: Int,
)

/**
 * The delete-list confirmation's state (LIST-04); null while closed. Confirm runs the delete in the application
 * scope: the flag is queued at once, also offline (M2.md L4), and the pass must outlive the screen that left.
 */
@HiltViewModel
class DeleteListViewModel
    @Inject
    constructor(
        private val lists: Lists,
        @ApplicationScope private val scope: CoroutineScope,
    ) : ViewModel() {
        private var listId: String? = null
        private val state = MutableStateFlow<DeleteAsk?>(null)
        val uiState: StateFlow<DeleteAsk?> = state

        /** Asks about [listId], named [name] with [itemCount] items; a draft for another list is dropped. */
        fun open(
            listId: String,
            name: String,
            itemCount: Int,
        ) {
            this.listId = listId
            state.value = DeleteAsk(name, itemCount)
        }

        /** Whether the confirmation, if any, is for the list [id]. */
        fun isFor(id: String): Boolean = listId == id

        /** The list [id] closed: its dialog goes with it; another list's stays. */
        fun closed(id: String) {
            if (isFor(id)) cancel()
        }

        /** Cancel changes nothing (LIST-04.2). */
        fun cancel() {
            state.value = null
        }

        /** Deletes the list (LIST-04.1) and closes; nothing happens while closed. */
        fun confirm() {
            val id = listId ?: return
            if (state.value == null) return
            state.value = null
            scope.launch { lists.delete(id) }
        }
    }
