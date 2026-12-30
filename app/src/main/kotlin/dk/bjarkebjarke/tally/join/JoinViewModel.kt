package dk.bjarkebjarke.tally.join

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dk.bjarkebjarke.tally.domain.connectivity.ConnectionResult
import dk.bjarkebjarke.tally.domain.connectivity.Connectivity
import dk.bjarkebjarke.tally.domain.connectivity.whenOnline
import dk.bjarkebjarke.tally.domain.household.CurrentMembership
import dk.bjarkebjarke.tally.domain.household.Households
import dk.bjarkebjarke.tally.domain.household.InviteLookup
import dk.bjarkebjarke.tally.domain.household.Invites
import dk.bjarkebjarke.tally.domain.household.Membership
import dk.bjarkebjarke.tally.domain.session.SessionState
import dk.bjarkebjarke.tally.household.JoinProgress
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/** What the join screen shows (HH-03). */
sealed interface JoinUiState {
    data object Loading : JoinUiState

    /** The invite's own household name (P2); [message] is the last confirm's refusal that leaves the screen open. */
    data class Open(
        val householdName: String,
        val joining: Boolean = false,
        val message: JoinMessage? = null,
    ) : JoinUiState

    /** Expired, used, revoked or never made, or its household was deleted. */
    data object Unusable : JoinUiState

    /** One household per user: leave the current one first. */
    data object AlreadyInHousehold : JoinUiState

    /** The link is of the household the user is in already. */
    data object OwnHousehold : JoinUiState

    /** The invite could not be read offline; [JoinViewModel.retry] reads it again. */
    data object NeedsConnection : JoinUiState

    data object Failed : JoinUiState

    /** The caller is a member now: the screen closes. */
    data object Joined : JoinUiState
}

/** Why the last confirm did not join; [OutOfStorage]: the phone has too little free space for it (M2-372.1.2.1). */
enum class JoinMessage { NeedsConnection, OutOfStorage, Failed }

/**
 * The join screen for the invite code of an opened link (HH-03): reads the invite for its household name, then joins
 * on confirm. Both need a connection (OQ-22), so they run through [Connectivity.whenOnline].
 */
@HiltViewModel
class JoinViewModel
    @Inject
    constructor(
        private val me: CurrentMembership,
        private val households: Households,
        private val connectivity: Connectivity,
        private val progress: JoinProgress,
        session: SessionState,
    ) : ViewModel() {
        private val state = MutableStateFlow<JoinUiState>(JoinUiState.Loading)
        val uiState: StateFlow<JoinUiState> = state.asStateFlow()
        private var code: String? = null
        private var job: Job? = null

        init {
            // Nobody signed in, by the session: what was read goes. The pending invite stays for the next account.
            viewModelScope.launch { session.signedIn().collect { if (!it) close() } }
        }

        /** Starts on [code]; the same code again changes nothing. */
        fun open(code: String) {
            if (code == this.code) return
            this.code = code
            retry()
        }

        /**
         * The screen closed: the next [open], even of the same code, reads again. `onInviteClose` must call it,
         * because the view model outlives the screen.
         */
        fun close() {
            job?.cancel()
            code = null
            state.value = JoinUiState.Loading
        }

        /** Reads the invite again (a connection came back, or the read failed). */
        fun retry() {
            val code = code ?: return
            job?.cancel()
            state.value = JoinUiState.Loading
            job =
                viewModelScope.launch {
                    val first = read(code)
                    state.value = first
                    if (first == JoinUiState.AlreadyInHousehold || first == JoinUiState.OwnHousehold) {
                        // M2-117 (review D-01): a removal or deletion notice's OK clears the household under this
                        // screen, which then reads the invite instead of still saying "leave it first".
                        me.current().first { it != null && it.householdId == null }
                        state.value = read(code)
                    }
                }
        }

        private suspend fun read(code: String): JoinUiState {
            val user = me.current().first()
            return when {
                user == null -> {
                    JoinUiState.Failed
                }

                user.householdId == Invites.householdId(code) -> {
                    JoinUiState.OwnHousehold
                }

                user.householdId != null -> {
                    JoinUiState.AlreadyInHousehold
                }

                else -> {
                    when (val read = connectivity.whenOnline { households.invite(code) }) {
                        ConnectionResult.NeedsConnection -> JoinUiState.NeedsConnection
                        is ConnectionResult.Done -> read.value.toState()
                    }
                }
            }
        }

        private fun InviteLookup.toState(): JoinUiState =
            when (this) {
                is InviteLookup.Open -> JoinUiState.Open(householdName)
                InviteLookup.Unusable -> JoinUiState.Unusable
                InviteLookup.Failed -> JoinUiState.Failed
            }

        fun confirm() {
            val code = code
            val current = state.value as? JoinUiState.Open
            if (code == null || current == null || current.joining) return
            state.value = current.copy(joining = true, message = null)
            job?.cancel()
            job =
                viewModelScope.launch {
                    progress.started()
                    val result =
                        try {
                            // Closing the screen must not end the wait: the commit goes on, and the household listens
                            // may only start again once it has landed (#732).
                            withContext(NonCancellable) { connectivity.whenOnline { households.join(code) } }
                        } finally {
                            progress.done() // the commit is done, or the join gave up
                        }
                    ensureActive() // a closed or newer screen does not show this answer
                    state.value =
                        when (result) {
                            ConnectionResult.NeedsConnection -> current.copy(message = JoinMessage.NeedsConnection)
                            is ConnectionResult.Done -> joined(result.value, current)
                        }
                }
        }

        private fun joined(
            result: Membership,
            open: JoinUiState.Open,
        ): JoinUiState =
            when (result) {
                is Membership.Member -> JoinUiState.Joined
                Membership.AlreadyInHousehold -> JoinUiState.AlreadyInHousehold
                Membership.InviteUnusable -> JoinUiState.Unusable
                Membership.NoRoom -> open.copy(message = JoinMessage.OutOfStorage)
                Membership.Failed -> open.copy(message = JoinMessage.Failed)
            }
    }
