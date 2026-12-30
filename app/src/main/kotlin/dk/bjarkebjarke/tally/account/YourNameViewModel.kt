package dk.bjarkebjarke.tally.account

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dk.bjarkebjarke.tally.domain.NameError
import dk.bjarkebjarke.tally.domain.Validation
import dk.bjarkebjarke.tally.domain.account.ProfileRepository
import dk.bjarkebjarke.tally.domain.account.Renaming
import dk.bjarkebjarke.tally.domain.connectivity.ConnectionResult
import dk.bjarkebjarke.tally.domain.connectivity.Connectivity
import dk.bjarkebjarke.tally.domain.connectivity.whenOnline
import dk.bjarkebjarke.tally.whileShown
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Account's "Your name" (AUTH-12, wireframe 43, M1-39.4): the saved name, followed live while a screen shows it
 * and for 5 seconds after (M2-343), and its edit dialog. "Save"
 * checks the name as create account does (wireframe 26) and runs [ProfileRepository.rename] only with a connection
 * (SYNC-03); the dialog closes once the rename is done and stays open with a message when it is not. An open
 * dialog and its typed name survive process death in the saved state (#866).
 */
@HiltViewModel
class YourNameViewModel
    @Inject
    constructor(
        private val profiles: ProfileRepository,
        private val connectivity: Connectivity,
        savedState: SavedStateHandle,
    ) : ViewModel() {
        private val state =
            MutableStateFlow(YourNameUiState(editing = savedState.get<String>(NAME_KEY)?.let(::NameEdit)))

        /** [state] as the screen gets it: who collects it says whether the name is shown. */
        private val shown = MutableStateFlow(state.value)
        val uiState: StateFlow<YourNameUiState> = shown.asStateFlow()
        private var renaming: Job? = null

        init {
            viewModelScope.launch {
                state.collect {
                    val typed = it.editing?.name
                    if (typed == null) savedState.remove<String>(NAME_KEY) else savedState[NAME_KEY] = typed
                    shown.value = it
                }
            }
            viewModelScope.launch {
                shown.whileShown {
                    profiles.savedName().collect { name ->
                        // No name: signed out (the view model outlives a sign-out in its activity), so the dialog goes.
                        if (name == null) renaming?.cancel()
                        state.update { it.copy(saved = name, editing = if (name == null) null else it.editing) }
                    }
                }
            }
        }

        /**
         * The "Your name" row: the dialog opens with the saved name. Nothing opens before the name is read (the field
         * would be empty), and an open dialog stays as it is.
         */
        fun edit() =
            state.update {
                if (it.saved == null || it.editing != null) it else it.copy(editing = NameEdit(it.saved))
            }

        /** The text typed; ignored while a rename runs, whose result closes the dialog with the name it sent. */
        fun nameChanged(name: String) =
            state.update {
                val open = it.editing?.takeUnless { edit -> edit.saving }
                it.copy(editing = open?.copy(name = name, error = null, message = null) ?: it.editing)
            }

        fun save() {
            val edit = state.value.editing?.takeUnless { it.saving } ?: return
            val error = Validation.name(edit.name)
            if (error != null) {
                state.update { it.copy(editing = edit.copy(error = error)) }
                return
            }
            state.update { it.copy(editing = edit.copy(saving = true, message = null)) }
            renaming =
                viewModelScope.launch {
                    val result = connectivity.whenOnline { profiles.rename(Validation.normalizedName(edit.name)) }
                    state.update { it.copy(editing = it.editing?.let { open -> ended(open, result) }) }
                }
        }

        /**
         * "Cancel", Back or a tap outside: the dialog closes and a running rename is cancelled, so its result reaches
         * no dialog. A rename still reading from the server writes nothing; one whose batch is committed is still sent.
         */
        fun cancel() {
            renaming?.cancel()
            state.update { it.copy(editing = null) }
        }

        private fun ended(
            open: NameEdit,
            result: ConnectionResult<Renaming>,
        ): NameEdit? {
            val message =
                when (result) {
                    ConnectionResult.Done(Renaming.Renamed) -> null
                    ConnectionResult.Done(Renaming.NoRoom) -> NameEditMessage.OutOfStorage
                    ConnectionResult.NeedsConnection -> NameEditMessage.NeedsConnection
                    else -> NameEditMessage.Failed
                }
            return message?.let { open.copy(saving = false, message = it) }
        }

        private companion object {
            const val NAME_KEY = "name"
        }
    }

/** What Account's "Your name" row and its dialog (wireframe 43) do; onName gets the text typed. */
data class YourNameActions(
    val onEdit: () -> Unit,
    val onName: (String) -> Unit,
    val onSave: () -> Unit,
    val onCancel: () -> Unit,
)

/** The saved name on Account's "Your name" row, and the edit dialog while it is open. */
data class YourNameUiState(
    val saved: String? = null,
    val editing: NameEdit? = null,
)

/** Wireframe 43 open: the [name] typed, its field [error], a rename running ([saving]) and how the last one ended. */
data class NameEdit(
    val name: String,
    val error: NameError? = null,
    val saving: Boolean = false,
    val message: NameEditMessage? = null,
)

/** Why the dialog is still open after "Save": no connection (SYNC-03), a full phone (M2-372.1.2.1), or it failed. */
enum class NameEditMessage { NeedsConnection, OutOfStorage, Failed }
