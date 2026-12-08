package dk.bjarkebjarke.tally.start

import dk.bjarkebjarke.tally.account.DeleteAccountUiState
import dk.bjarkebjarke.tally.domain.account.AccountProfiles
import dk.bjarkebjarke.tally.domain.account.DeleteAccount
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Where the start's finish of an unfinished account deletion (M1-32.8) is. */
sealed interface ResumeState {
    /** The resume has not answered yet: the gates wait. */
    data object Checking : ResumeState

    /** Nothing more to finish; [transferFirst] shows wireframe 38 first (the user is an owner with other members). */
    data class Done(
        val transferFirst: Boolean = false,
    ) : ResumeState

    /** The deletion needs the user (the recent sign-in) or a retry: the gates wait, [ui] is the dialog. */
    data class Blocked(
        val ui: DeleteAccountUiState,
    ) : ResumeState
}

/** Stub: runs the resume and shows nothing of it yet (the tests come first, M1-32.8). */
class ResumeDeletion
    @Inject
    constructor(
        private val deleteAccount: DeleteAccount,
        private val profiles: AccountProfiles,
    ) {
        private val state = MutableStateFlow<ResumeState>(ResumeState.Checking)
        private var password = ""
        val current: StateFlow<ResumeState> = state.asStateFlow()

        fun begin(scope: CoroutineScope) {
            scope.launch { deleteAccount.resume() }
        }

        fun dismissed() = Unit

        fun confirm() {
            profiles.current()
        }

        fun passwordChanged(password: String) {
            this.password = password
        }

        fun submitPassword() = Unit

        fun togglePasswordShown() = Unit

        fun transferFirstSeen() = Unit
    }
