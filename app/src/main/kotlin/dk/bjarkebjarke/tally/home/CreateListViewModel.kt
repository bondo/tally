package dk.bjarkebjarke.tally.home

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dk.bjarkebjarke.tally.domain.NameError
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.Lists
import dk.bjarkebjarke.tally.domain.session.SessionState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/** The create-list dialog's inputs (LIST-02; wireframe 04): the type is chosen here once and fixed after create. */
data class CreateListDraft(
    val name: String,
    val kind: ListKind,
    val error: NameError?,
)

/** A list just created: its id and type. */
data class CreatedList(
    val id: String,
    val kind: ListKind,
)

/** The controls of the create-list dialog. */
data class CreateListActions(
    val onName: (String) -> Unit,
    val onKind: (ListKind) -> Unit,
    val onCreate: () -> Unit,
    val onCancel: () -> Unit,
)

/**
 * The create-list dialog's state (LIST-02); null while it is closed. The draft lives here and in [savedState], so it
 * survives a rotation and the death of the process (M2-65).
 * Validation and trimming are [Lists.create]'s (ListValidation): an invalid name comes back as the field error.
 */
@HiltViewModel
class CreateListViewModel
    @Inject
    constructor(
        private val lists: Lists,
        private val savedState: SavedStateHandle,
        session: SessionState,
    ) : ViewModel() {
        private val state = MutableStateFlow(restoredDraft())
        val uiState: StateFlow<CreateListDraft?> = state.asStateFlow()

        private val createdList = MutableStateFlow<CreatedList?>(null)

        /** The list just created, until [createdShown]: the screen opens it (state, not a callback). */
        val created: StateFlow<CreatedList?> = createdList.asStateFlow()

        /** How often nobody was signed in: a create's answer from before the last time is dropped. */
        private var signOuts = 0

        init {
            state.onEach(::saveDraft).launchIn(viewModelScope)
            // Nobody signed in, by the session: the next person does not see what was typed or made.
            viewModelScope.launch { session.signedIn().collect { if (!it) drop() } }
        }

        private fun drop() {
            signOuts++
            state.value = null
            createdList.value = null
        }

        /** "Create list": the dialog opens with an empty name and the plain type; an open dialog stays as it is. */
        fun open() = state.update { it ?: CreateListDraft("", ListKind.PLAIN, null) }

        fun nameChanged(name: String) = state.update { it?.copy(name = name, error = null) }

        fun kindChosen(kind: ListKind) = state.update { it?.copy(kind = kind) }

        fun cancel() {
            state.value = null
        }

        /**
         * Creates the list; on success the dialog closes and [created] holds the new list. An invalid name keeps the
         * dialog open with the field error and creates nothing.
         */
        fun create() {
            val draft = state.value ?: return
            val asked = signOuts
            viewModelScope.launch {
                val result = lists.create(draft.kind, draft.name)
                if (asked != signOuts) return@launch
                // Failed: nobody is signed in or a sign-out is ending, and the start gates leave this screen.
                when (result) {
                    is ListCreation.Created -> {
                        state.value = null
                        createdList.value = CreatedList(result.id, draft.kind)
                    }

                    is ListCreation.InvalidName -> {
                        state.update { it?.copy(error = result.error) }
                    }

                    ListCreation.Failed -> {
                        state.update { it }
                    }

                    // the home's message says so, which waits till the dialog is closed (M2-372)
                    ListCreation.NoRoom -> {
                        state.value = null
                    }
                }
            }
        }

        private fun saveDraft(draft: CreateListDraft?) {
            savedState[OPEN_KEY] = draft != null
            savedState[NAME_KEY] = draft?.name
            savedState[KIND_KEY] = draft?.kind?.name
        }

        private fun restoredDraft(): CreateListDraft? =
            if (savedState.get<Boolean>(OPEN_KEY) != true) {
                null
            } else {
                val kind = savedState.get<String>(KIND_KEY)?.let { runCatching { ListKind.valueOf(it) }.getOrNull() }
                CreateListDraft(savedState.get<String>(NAME_KEY).orEmpty(), kind ?: ListKind.PLAIN, null)
            }

        /** The screen has opened [created]. */
        fun createdShown() {
            createdList.value = null
        }

        private companion object {
            const val OPEN_KEY = "createList.open"
            const val NAME_KEY = "createList.name"
            const val KIND_KEY = "createList.kind"
        }
    }
