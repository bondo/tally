package dk.bjarkebjarke.tally.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dk.bjarkebjarke.tally.domain.NameError
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.Lists
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/** The create-list dialog's inputs (LIST-02; wireframe 04): the type is chosen here once and fixed after create. */
data class CreateListDraft(
    val name: String,
    val kind: ListKind,
    val error: NameError?,
)

/** The controls of the create-list dialog. */
data class CreateListActions(
    val onName: (String) -> Unit,
    val onKind: (ListKind) -> Unit,
    val onCreate: () -> Unit,
    val onCancel: () -> Unit,
)

/**
 * The create-list dialog's state (LIST-02); null while it is closed. The draft lives here, so it survives a rotation.
 * Validation and trimming are [Lists.create]'s (ListValidation): an invalid name comes back as the field error.
 */
@HiltViewModel
class CreateListViewModel
    @Inject
    constructor(
        private val lists: Lists,
    ) : ViewModel() {
        private val state = MutableStateFlow<CreateListDraft?>(null)
        val uiState: StateFlow<CreateListDraft?> = state.asStateFlow()
        private val createdId = MutableStateFlow<String?>(null)

        /** The id of the list just created, until [createdShown]: the screen opens it (state, not a callback). */
        val created: StateFlow<String?> = createdId.asStateFlow()

        /** "Create list": the dialog opens with an empty name and the plain type; an open dialog stays as it is. */
        fun open() = state.update { it ?: CreateListDraft("", ListKind.PLAIN, null) }

        fun nameChanged(name: String) = state.update { it?.copy(name = name, error = null) }

        fun kindChosen(kind: ListKind) = state.update { it?.copy(kind = kind) }

        fun cancel() {
            state.value = null
        }

        /**
         * Creates the list; on success the dialog closes and [created] holds the new id. An invalid name keeps the
         * dialog open with the field error and creates nothing.
         */
        fun create() {
            val draft = state.value ?: return
            viewModelScope.launch {
                // Failed: nobody is signed in, and the start gates leave this screen.
                when (val result = lists.create(draft.kind, draft.name)) {
                    is ListCreation.Created -> {
                        state.value = null
                        createdId.value = result.id
                    }

                    is ListCreation.InvalidName -> {
                        state.update { it?.copy(error = result.error) }
                    }

                    ListCreation.Failed -> {
                        state.update { it }
                    }
                }
            }
        }

        /** The screen has opened [created]. */
        fun createdShown() {
            createdId.value = null
        }
    }
