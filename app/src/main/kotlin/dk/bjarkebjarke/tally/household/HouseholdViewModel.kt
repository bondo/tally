package dk.bjarkebjarke.tally.household

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

private const val DAY_MS = 24 * 60 * 60 * 1000L

/**
 * Right after the user's own create, the household listener may reach the server before the create batch has
 * committed: the rules refuse it (a listener ends on its first error, shown as Gone). For [CREATE_WINDOW_MS] after a
 * create tap, a refusal is listened to again, up to [CREATE_RETRIES] times, [CREATE_RETRY_MS] apart (#724).
 */
private const val CREATE_WINDOW_MS = 60_000L
private const val CREATE_RETRIES = 3
private const val CREATE_RETRY_MS = 1_000L

/**
 * The household screen's state (HH-01, HH-02, HH-04): the user doc says which household the user is in, and server
 * calls run through [Connectivity.whenOnline] (OQ-22). Hilt builds it with the phone's clock; tests pass their own.
 */
@HiltViewModel
class HouseholdViewModel(
    private val me: CurrentMembership,
    private val households: Households,
    private val details: HouseholdDetails,
    private val connectivity: Connectivity,
    private val clock: () -> Long,
) : ViewModel() {
    @Inject
    constructor(
        me: CurrentMembership,
        households: Households,
        details: HouseholdDetails,
        connectivity: Connectivity,
    ) : this(me, households, details, connectivity, System::currentTimeMillis)

    private val state = MutableStateFlow(HouseholdUiState())
    val uiState: StateFlow<HouseholdUiState> = state.asStateFlow()
    private var watching: Job? = null
    private var createdAtMs: Long? = null

    init {
        viewModelScope.launch {
            me.current().distinctUntilChanged().collect { user -> follow(user?.uid.orEmpty(), user?.householdId) }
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
                launch { showHousehold(householdId) }
                launch { details.members(householdId).collect { m -> state.update { it.copy(members = m.orEmpty()) } } }
                refreshInvites(householdId)
            }
    }

    /** The household doc's state; a refusal within the create window listens again ([CREATE_WINDOW_MS]). */
    private suspend fun showHousehold(householdId: String) {
        val created = createdAtMs
        var retries = if (created != null && clock() - created < CREATE_WINDOW_MS) CREATE_RETRIES else 0
        do {
            var refused = false
            details
                .household(householdId)
                .takeWhile { s ->
                    refused = s == HouseholdState.Gone && retries > 0
                    if (!refused) state.update { it.copy(household = s) }
                    !refused
                }.collect {}
            if (refused) {
                retries--
                delay(CREATE_RETRY_MS)
            }
        } while (refused)
    }

    private suspend fun refreshInvites(householdId: String) {
        val open = connectivity.whenOnline { details.openInvites(householdId) }
        val invites = (open as? ConnectionResult.Done)?.value
        state.update {
            when {
                it.householdId != householdId -> it
                invites == null -> it.copy(invitesFailed = true)
                else -> it.copy(invites = rows(invites, clock()), invitesFailed = false)
            }
        }
    }

    /** Reads the open invites again after a failed read (the "retry" of [HouseholdUiState.invitesFailed]). */
    fun retryInvites() {
        val householdId = state.value.householdId ?: return
        viewModelScope.launch { refreshInvites(householdId) }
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
        createdAtMs = clock()
        viewModelScope.launch {
            val result = connectivity.whenOnline { households.create(Validation.normalizedName(current.newName)) }
            state.update { it.copy(busy = false, message = createMessage(result)) }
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

    /** Opens the confirmation of a leave, remove, make owner or delete (wireframes 34 to 37); null cancels. */
    fun ask(what: ManageConfirm?) =
        state.update { it.copy(confirm = what, message = if (what == null) it.message else null) }

    /** The confirmed write (HH-04, HH-06): its result is a message, or the listeners moving on. */
    fun confirm() {
        val current = state.value
        val what = current.confirm
        val householdId = current.householdId
        if (what == null || householdId == null || current.busy) return
        state.update { it.copy(confirm = null, busy = true, message = null) }
        viewModelScope.launch {
            val result = connectivity.whenOnline { households.manage(what, householdId) }
            val message = if (result is ConnectionResult.Done) result.value else HouseholdMessage.NeedsConnection
            state.update { it.copy(busy = false, message = message) }
        }
    }

    fun revoke(code: String) {
        state.update { it.copy(message = null) }
        viewModelScope.launch {
            val result = connectivity.whenOnline { details.revokeInvite(code) }
            val revoked = result is ConnectionResult.Done && result.value
            state.update {
                when {
                    revoked -> it.copy(invites = it.invites.filterNot { row -> row.code == code })
                    result is ConnectionResult.Done -> it.copy(message = HouseholdMessage.RevokeFailed)
                    else -> it.copy(message = HouseholdMessage.NeedsConnection)
                }
            }
        }
    }
}

private fun rows(
    invites: List<OpenInvite>,
    now: Long,
): List<InviteRow> = splitAtExpiry(invites, now).first.map { InviteRow(it.code, daysLeft(it.expiresAtMs - now)) }

private fun daysLeft(remainingMs: Long): Int = ((remainingMs + DAY_MS - 1) / DAY_MS).toInt().coerceAtLeast(1)

private fun createMessage(result: ConnectionResult<Membership>): HouseholdMessage? =
    when {
        result !is ConnectionResult.Done -> HouseholdMessage.NeedsConnection
        result.value is Membership.Member -> null
        result.value == Membership.AlreadyInHousehold -> HouseholdMessage.AlreadyInHousehold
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
    /** The invites could not be read, so "none" is not known: [HouseholdViewModel.retryInvites]. */
    val invitesFailed: Boolean = false,
    val busy: Boolean = false,
    val message: HouseholdMessage? = null,
    /** A new invite's code for the screen to share, then [HouseholdViewModel.shared]. */
    val shareCode: String? = null,
    /** The leave, remove, make owner or delete the user was asked to confirm. */
    val confirm: ManageConfirm? = null,
)

/** A write of HH-04 to HH-06 behind a confirmation; [name] is the member's display name. */
sealed interface ManageConfirm {
    data object Leave : ManageConfirm

    data object Delete : ManageConfirm

    data class Remove(
        val uid: String,
        val name: String,
    ) : ManageConfirm

    data class MakeOwner(
        val uid: String,
        val name: String,
    ) : ManageConfirm
}

enum class HouseholdMessage {
    NeedsConnection,
    CreateFailed,
    AlreadyInHousehold,
    InviteFailed,
    RevokeFailed,
    TransferFirst,
    ManageFailed,
}
