package dk.bjarkebjarke.tally.household

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dk.bjarkebjarke.tally.domain.NameError
import dk.bjarkebjarke.tally.domain.Validation
import dk.bjarkebjarke.tally.domain.connectivity.ConnectionResult
import dk.bjarkebjarke.tally.domain.connectivity.Connectivity
import dk.bjarkebjarke.tally.domain.connectivity.whenOnline
import dk.bjarkebjarke.tally.domain.household.CurrentMembership
import dk.bjarkebjarke.tally.domain.household.HouseholdDetails
import dk.bjarkebjarke.tally.domain.household.HouseholdMember
import dk.bjarkebjarke.tally.domain.household.HouseholdState
import dk.bjarkebjarke.tally.domain.household.Households
import dk.bjarkebjarke.tally.domain.household.Membership
import dk.bjarkebjarke.tally.domain.household.OpenInvite
import dk.bjarkebjarke.tally.domain.household.splitAtExpiry
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private const val DAY_MS = 24 * 60 * 60 * 1000L

/**
 * (M1-195 adds `@HiltViewModel` and `@Inject`, with the bindings of its three interfaces.)
 * The household screen's state (HH-01 create, HH-02 invite and revoke, HH-04 members; wireframes 14 and 15). The user
 * doc says which household the user is in; a create or a join moves it, and the screen follows. Every call that writes
 * or reads from the server runs through [Connectivity.whenOnline] (OQ-22).
 */
class HouseholdViewModel(
    private val me: CurrentMembership,
    private val households: Households,
    private val details: HouseholdDetails,
    private val connectivity: Connectivity,
    private val clock: () -> Long = System::currentTimeMillis,
) : ViewModel() {
    private val state = MutableStateFlow(HouseholdUiState())
    val uiState: StateFlow<HouseholdUiState> = state.asStateFlow()
    private var watching: Job? = null

    init {
        viewModelScope.launch {
            me.current().distinctUntilChanged().collect { user -> follow(user?.uid ?: "", user?.householdId) }
        }
    }

    private fun follow(
        uid: String,
        householdId: String?,
    ) {
        watching?.cancel()
        state.update {
            HouseholdUiState(loaded = uid.isNotEmpty(), myUid = uid, householdId = householdId, newName = it.newName)
        }
        if (householdId == null) return
        watching =
            viewModelScope.launch {
                launch { details.household(householdId).collect { s -> state.update { it.copy(household = s) } } }
                launch { details.members(householdId).collect { m -> state.update { it.copy(members = m.orEmpty()) } } }
                refreshInvites(householdId)
            }
    }

    private suspend fun refreshInvites(householdId: String) {
        val open = connectivity.whenOnline { details.openInvites(householdId) }
        val invites = (open as? ConnectionResult.Done)?.value ?: return
        state.update { it.copy(invites = rows(invites, clock())) }
    }

    fun nameChanged(name: String) = state.update { it.copy(newName = name, nameError = null) }

    fun create() {
        val current = state.value
        if (current.busy) return
        val error = Validation.name(current.newName)
        if (error != null) {
            state.update { it.copy(nameError = error) }
            return
        }
        state.update { it.copy(busy = true, message = null) }
        viewModelScope.launch {
            val result = connectivity.whenOnline { households.create(Validation.normalizedName(current.newName)) }
            val message =
                when (result) {
                    ConnectionResult.NeedsConnection -> HouseholdMessage.NeedsConnection
                    is ConnectionResult.Done -> createMessage(result.value)
                }
            state.update { it.copy(busy = false, message = message) }
        }
    }

    /** "Invite someone": makes the code; the screen shares it and calls [shared]. */
    fun invite() {
        val householdId = state.value.householdId ?: return
        if (state.value.busy) return
        state.update { it.copy(busy = true, message = null) }
        viewModelScope.launch {
            val result = connectivity.whenOnline { households.createInvite(householdId) }
            val code = (result as? ConnectionResult.Done)?.value
            state.update {
                it.copy(
                    busy = false,
                    shareCode = code,
                    message =
                        when {
                            result == ConnectionResult.NeedsConnection -> HouseholdMessage.NeedsConnection
                            code == null -> HouseholdMessage.InviteFailed
                            else -> null
                        },
                )
            }
            if (code != null) refreshInvites(householdId)
        }
    }

    fun shared() = state.update { it.copy(shareCode = null) }

    fun revoke(code: String) {
        viewModelScope.launch {
            val result = connectivity.whenOnline { details.revokeInvite(code) }
            state.update {
                when {
                    result == ConnectionResult.NeedsConnection -> {
                        it.copy(message = HouseholdMessage.NeedsConnection)
                    }

                    (result as ConnectionResult.Done).value -> {
                        it.copy(invites = it.invites.filterNot { row -> row.code == code })
                    }

                    else -> {
                        it.copy(message = HouseholdMessage.RevokeFailed)
                    }
                }
            }
        }
    }

    fun messageShown() = state.update { it.copy(message = null) }
}

private fun rows(
    invites: List<OpenInvite>,
    now: Long,
): List<InviteRow> = splitAtExpiry(invites, now).first.map { InviteRow(it.code, daysLeft(it.expiresAtMs - now)) }

private fun daysLeft(remainingMs: Long): Int = ((remainingMs + DAY_MS - 1) / DAY_MS).toInt().coerceAtLeast(1)

private fun createMessage(result: Membership): HouseholdMessage? =
    when (result) {
        is Membership.Member -> null
        Membership.AlreadyInHousehold -> HouseholdMessage.AlreadyInHousehold
        else -> HouseholdMessage.CreateFailed
    }

/** One open invite as the screen lists it: [daysLeft] rounded up, at least 1. */
data class InviteRow(
    val code: String,
    val daysLeft: Int,
)

data class HouseholdUiState(
    /** The user doc has been read. */
    val loaded: Boolean = false,
    val myUid: String = "",
    /** Null: not in a household, so the create form shows (HH-01). */
    val householdId: String? = null,
    val newName: String = "",
    val nameError: NameError? = null,
    /** The household doc as its listener sees it; null until the first read. */
    val household: HouseholdState? = null,
    val members: List<HouseholdMember> = emptyList(),
    val invites: List<InviteRow> = emptyList(),
    val busy: Boolean = false,
    val message: HouseholdMessage? = null,
    /** A new invite's code for the screen to share, then [HouseholdViewModel.shared]. */
    val shareCode: String? = null,
)

enum class HouseholdMessage { NeedsConnection, CreateFailed, AlreadyInHousehold, InviteFailed, RevokeFailed }
