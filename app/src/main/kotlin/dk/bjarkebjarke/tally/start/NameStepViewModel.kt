package dk.bjarkebjarke.tally.start

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dk.bjarkebjarke.tally.domain.NameError
import dk.bjarkebjarke.tally.domain.Validation
import dk.bjarkebjarke.tally.domain.account.AccountProfile
import dk.bjarkebjarke.tally.domain.account.AccountProfiles
import dk.bjarkebjarke.tally.domain.account.NameSaving
import dk.bjarkebjarke.tally.domain.account.ProfileRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * The name step's state (AUTH-12, wireframe 42, M1-39.2): the field starts with the Auth profile's name (Google's,
 * [AccountProfiles]), and Continue ([save]) checks it and saves it through [ProfileRepository.saveName], which queues
 * the write and never throws; the start gate then leaves the step (FirestoreNameState follows the queued write). On a
 * full phone nothing is saved and the step stays and says so (SYNC-01.7).
 * The typed name survives process death in [savedState], also after Continue (a refused save brings the step back),
 * kept with the email of the account it was typed for: a view model outlives a sign-out in its activity, so [opened]
 * starts another account from its own profile name.
 */
@HiltViewModel
class NameStepViewModel
    @Inject
    constructor(
        private val accounts: AccountProfiles,
        private val names: ProfileRepository,
        private val savedState: SavedStateHandle,
    ) : ViewModel() {
        private val state = MutableStateFlow(NameStepUiState())
        val uiState: StateFlow<NameStepUiState> = state.asStateFlow()

        init {
            val profile = accounts.current()
            claimFor(profile)
            state.value = startingState(profile)
        }

        /** The step opened: another account than the one the name was typed for starts from its own profile. */
        fun opened() {
            val profile = accounts.current()
            if (claimFor(profile)) state.value = startingState(profile)
        }

        /** Keeps the saved state for [profile]'s account, dropping another account's typed name; true if it did. */
        private fun claimFor(profile: AccountProfile): Boolean {
            if (savedState.contains(ACCOUNT_KEY) && savedState.get<String>(ACCOUNT_KEY) == profile.email) return false
            savedState[ACCOUNT_KEY] = profile.email
            savedState.remove<String>(NAME_KEY)
            return true
        }

        private fun startingState(profile: AccountProfile) =
            NameStepUiState(name = savedState[NAME_KEY] ?: profile.name.orEmpty(), fromGoogle = profile.name != null)

        fun nameChanged(name: String) {
            savedState[NAME_KEY] = name
            state.update { it.copy(name = name, nameError = null) }
        }

        /** Continue: an empty or too long name shows its field error and saves nothing. */
        fun save() {
            val current = state.value
            if (current.busy) return
            val error = Validation.name(current.name)
            if (error != null) {
                state.update { it.copy(nameError = error) }
                return
            }
            state.update { it.copy(busy = true) }
            viewModelScope.launch {
                val saving = names.saveName(Validation.normalizedName(current.name))
                state.update { it.saved(saving) }
            }
        }

        private fun NameStepUiState.saved(saving: NameSaving): NameStepUiState {
            val noRoom = saving == NameSaving.NoRoom
            return copy(busy = false, outOfStorage = noRoom, refusals = if (noRoom) refusals + 1 else refusals)
        }

        /** The screen has shown that the phone is out of storage: it does not show it again. */
        fun messageShown() = state.update { it.copy(outOfStorage = false) }

        private companion object {
            const val NAME_KEY = "name"
            const val ACCOUNT_KEY = "account"
        }
    }

data class NameStepUiState(
    val name: String = "",
    /** The field started with the Google account's name: the note says so (wireframe 42). */
    val fromGoogle: Boolean = false,
    val nameError: NameError? = null,
    /** The name is being saved: Continue waits. */
    val busy: Boolean = false,
    /** The name was not saved, as the phone has too little free space (SYNC-01.7): said once. */
    val outOfStorage: Boolean = false,
    /** How many saves a full phone refused, so that the screen tells one from the next. */
    val refusals: Int = 0,
)
