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

/** The delete-list confirmation's state (LIST-04); null while closed. */
@HiltViewModel
class DeleteListViewModel
    @Inject
    constructor(
        private val lists: Lists,
        @ApplicationScope private val scope: CoroutineScope,
    ) : ViewModel() {
        private val state = MutableStateFlow<DeleteAsk?>(null)
        val uiState: StateFlow<DeleteAsk?> = state

        private var listId: String? = null

        fun open(
            listId: String,
            name: String,
            itemCount: Int,
        ) {
            this.listId = listId
            state.value = DeleteAsk(name, itemCount)
        }

        fun isFor(id: String): Boolean = listId == id

        fun cancel() = Unit

        fun confirm() {
            state.value = null
            scope.launch { lists.finishDeletes() }
        }
    }
