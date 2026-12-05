package dk.bjarkebjarke.tally.account

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dk.bjarkebjarke.tally.domain.NameError
import dk.bjarkebjarke.tally.domain.account.ProfileRepository
import dk.bjarkebjarke.tally.domain.connectivity.Connectivity
import dk.bjarkebjarke.tally.domain.connectivity.whenOnline
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Account's "Your name" (AUTH-12, wireframe 43). Stub: the test comes first. */
@HiltViewModel
class YourNameViewModel
    @Inject
    constructor(
        private val profiles: ProfileRepository,
        private val connectivity: Connectivity,
    ) : ViewModel() {
        private val state = MutableStateFlow(YourNameUiState())
        val uiState: StateFlow<YourNameUiState> = state.asStateFlow()

        fun edit() = Unit

        fun nameChanged(name: String) = state.update { it.copy(editing = NameEdit(name)) }

        /** Stub: renames whatever was typed, unchecked, and keeps the dialog open. */
        fun save() {
            val name = state.value.editing?.name ?: return
            viewModelScope.launch { connectivity.whenOnline { profiles.rename(name) } }
        }

        fun cancel() = Unit
    }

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

/** Why the dialog is still open after "Save": no connection (SYNC-03), or the rename failed. */
enum class NameEditMessage { NeedsConnection, Failed }
