package dk.bjarkebjarke.tally.household

import androidx.lifecycle.SavedStateHandle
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
import dk.bjarkebjarke.tally.domain.household.InviteResult
import dk.bjarkebjarke.tally.domain.household.Membership
import dk.bjarkebjarke.tally.domain.household.OpenInvite
import dk.bjarkebjarke.tally.domain.household.Revoking
import dk.bjarkebjarke.tally.domain.household.splitAtExpiry
import dk.bjarkebjarke.tally.domain.session.SessionState
import dk.bjarkebjarke.tally.domain.start.UpdateRechecks
import dk.bjarkebjarke.tally.whileShown
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import javax.inject.Inject

private const val DAY_MS = 24 * 60 * 60 * 1000L
private const val NAME_KEY = "name"

/** Whose [NAME_KEY] it is. */
private const val OWNER_KEY = "owner"

/** What the phone holds for [HouseholdViewModel], as one constructor parameter. */
class PhoneState(
    val savedState: SavedStateHandle,
    /** Firebase Auth's: it says who is signed in without a connection to the server. */
    val session: SessionState,
    val clock: () -> Long = System::currentTimeMillis,
)

/** What Hilt makes the [PhoneState] of, with the phone's clock. */
class PhoneSources
    @Inject
    constructor(
        val savedState: SavedStateHandle,
        val session: SessionState,
    )

/**
 * What [HouseholdViewModel] shares with the rest of the app, as one constructor parameter: the [joins] it follows and
 * the [rechecks] it asks.
 */
class AppSignals
    @Inject
    constructor(
        val joins: JoinProgress,
        val rechecks: UpdateRechecks,
    )

/**
 * The household screen's state (HH-01, HH-02, HH-04): the user doc says which household the user is in, and server
 * calls run through [Connectivity.whenOnline] (OQ-22). The typed household name survives process death for the account
 * that typed it, until the form is done with or that account signs out (#1266). The user doc and the household are
 * listened to only while the screen is shown (M2-343). Hilt builds it with the phone's clock; tests pass their own.
 */
@HiltViewModel
class HouseholdViewModel(
    private val me: CurrentMembership,
    private val households: Households,
    private val details: HouseholdDetails,
    private val connectivity: Connectivity,
    private val signals: AppSignals,
    private val phone: PhoneState,
) : ViewModel() {
    @Inject
    constructor(
        me: CurrentMembership,
        households: Households,
        details: HouseholdDetails,
        connectivity: Connectivity,
        signals: AppSignals,
        sources: PhoneSources,
    ) : this(me, households, details, connectivity, signals, PhoneState(sources.savedState, sources.session))

    private val state = MutableStateFlow(HouseholdUiState(newName = phone.savedState[NAME_KEY] ?: ""))

    /** [state] as the screen gets it: who collects it says whether the screen is shown. */
    private val shown = MutableStateFlow(state.value)
    val uiState: StateFlow<HouseholdUiState> = shown.asStateFlow()
    private var watching: Job? = null
    private var inviteReads = 0

    /** The household listeners run; when they start, they read the invites too. */
    private var listening = false

    /**
     * A create of the user's own is in flight. Its local write shows the new `householdId` before the batch commits,
     * so the listeners start early and the rules refuse them (#724): what they show meanwhile is dropped, and they
     * start again once the create is done.
     */
    private var creating = false

    /** A create or a join of the user's own is open: the same early local write, the same refusals (#724, #732). */
    private val settling get() = creating || signals.joins.joining.value

    /** At a new visit the last one's messages go and the invites are read again; a running create or change stays. */
    val visits =
        ScreenVisits {
            state.update { it.copy(message = null, nameError = null, inviteLimitResetsAt = null, shareCode = null) }
            // A create or join still open reads them when it is done, stopped listeners when they start again.
            if (!settling && listening) retryInvites()
        }

    init {
        viewModelScope.launch {
            state.collect {
                phone.savedState.keepName(it)
                shown.value = it
            }
        }
        viewModelScope.launch {
            var wasJoining = false
            signals.joins.joining.collect { joining ->
                // The join is done (the commit is in): listen again, whatever the refusals meanwhile.
                if (wasJoining && !joining) {
                    state.value.householdId?.let {
                        state.update { joined -> joined.copy(newName = "") }
                        watch(it)
                    }
                }
                wasJoining = joining
            }
        }
        viewModelScope.launch {
            shown.whileShown {
                me.current().distinctUntilChanged().collect { follow(it?.uid.orEmpty(), it?.householdId) }
            }
        }
        // A sign-out while the user doc is not listened to still empties what its account saw and typed.
        viewModelScope.launch { phone.session.signedIn().collect { if (!it) follow("", null) } }
    }

    private fun follow(
        uid: String,
        householdId: String?,
    ) {
        // Shown again and the user doc says what it said: what the user was doing stays.
        val last = state.value
        if (last.loaded && uid == last.myUid && householdId == last.householdId) return
        watching?.cancel()
        // Signed out, or another account: what was typed is not theirs to see. In a household, but for the early write
        // of a create or join still open: the form is done with. Both in the one update, so no state pairs them.
        val mine = uid.isNotEmpty() && uid == phone.savedState.get<String>(OWNER_KEY)
        val done = householdId != null && !settling
        state.update {
            val name = if (mine && !done) it.newName else ""
            HouseholdUiState(loaded = uid.isNotEmpty(), myUid = uid, householdId = householdId, newName = name)
        }
        if (householdId == null) return
        watch(householdId)
    }

    private fun watch(householdId: String) {
        watching?.cancel()
        watching =
            viewModelScope.launch {
                shown.whileShown {
                    coroutineScope {
                        listening = true
                        coroutineContext.job.invokeOnCompletion { listening = false }
                        launch {
                            // A new owner changes which invites this user may list and revoke, so they are read again
                            // (M2-316).
                            var owner: String? = null
                            details.household(householdId).collect { s ->
                                if (!(settling && s == HouseholdState.Gone)) state.update { it.copy(household = s) }
                                if (s is HouseholdState.Live) {
                                    if (owner != null && owner != s.ownerUid) launch { refreshInvites(householdId) }
                                    owner = s.ownerUid
                                }
                            }
                        }
                        launch {
                            // The invites are read once: a join deletes the used invite, so a changed member set after
                            // the first emission reads them again (#726). A rename, or a null list later on, changes
                            // nothing.
                            var known: Set<String>? = null
                            details.members(householdId).collect { m ->
                                if (!(settling && m == null)) state.update { it.copy(members = m.orEmpty()) }
                                val uids = m?.map { it.uid }?.toSet()
                                if (uids == null) {
                                    if (known == null) known = emptySet()
                                } else {
                                    if (known != null && known != uids) {
                                        launch { refreshInvites(householdId) }
                                    }
                                    known = uids
                                }
                            }
                        }
                        refreshInvites(householdId, quietly = settling)
                    }
                }
            }
    }

    /** Only the latest started read shows its result: an older, slower one must not bring back a deleted invite. */
    private suspend fun refreshInvites(
        householdId: String,
        quietly: Boolean = false,
    ) {
        val read = ++inviteReads
        val open = connectivity.whenOnline { details.openInvites(householdId) }
        val invites = (open as? ConnectionResult.Done)?.value
        state.update {
            when {
                it.householdId != householdId || read != inviteReads -> it
                invites == null -> if (quietly) it else it.copy(invitesFailed = true)
                else -> it.copy(invites = rows(invites, phone.clock()), invitesFailed = false)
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
        state.update { it.starting().copy(busy = true) }
        creating = true
        viewModelScope.launch {
            val result = connectivity.whenOnline { households.create(Validation.normalizedName(current.newName)) }
            creating = false
            val created = ((result as? ConnectionResult.Done)?.value as? Membership.Member)?.householdId
            // Created, or in a household after all (joined on another phone): the form is done with, unless another
            // account has signed in meanwhile: its text stays.
            state.update {
                val done = it.myUid == current.myUid && (created != null || it.householdId != null)
                val name = if (done) "" else it.newName
                it.copy(busy = false, message = createMessage(result), newName = name)
            }
            if (created != null && created == state.value.householdId) watch(created) // the commit is done
        }
    }

    /** "Invite someone": makes the code; the screen shares it and calls [used]. */
    fun invite() {
        val householdId = state.value.householdId ?: return
        if (state.value.busy) return
        state.update { it.starting().copy(busy = true) }
        val asked = visits.closes
        viewModelScope.launch {
            val result = connectivity.whenOnline { households.createInvite(householdId) }
            val made = (result as? ConnectionResult.Done)?.value
            val code = (made as? InviteResult.Created)?.code
            // HH-02.4: an app too old for the rules is refused; the update gate reads again, as for the open list
            if (made == InviteResult.Refused) signals.rechecks.ask()
            state.update {
                it.copy(
                    busy = false,
                    // Left meanwhile: no share sheet at a later opening; the invite is in the list.
                    shareCode = code.takeIf { asked == visits.closes },
                    inviteLimitResetsAt = (made as? InviteResult.LimitReached)?.resetsAtMs,
                    message =
                        when {
                            result == ConnectionResult.NeedsConnection -> HouseholdMessage.NeedsConnection
                            made is InviteResult.LimitReached -> HouseholdMessage.InviteLimitReached
                            made == InviteResult.Refused -> HouseholdMessage.InviteRefused
                            made == InviteResult.NoRoom -> HouseholdMessage.OutOfStorage
                            code == null -> HouseholdMessage.InviteFailed
                            else -> null
                        },
                )
            }
            if (code != null) refreshInvites(householdId)
        }
    }

    /** The screen is done with [what]: it is not handed to it again. */
    fun used(what: OneOff) =
        state.update {
            when (what) {
                OneOff.ShareCode -> it.copy(shareCode = null)
                OneOff.Message -> it.copy(message = null, inviteLimitResetsAt = null)
            }
        }

    /** Opens the confirmation of a leave, remove, make owner or delete (wireframes 34 to 37); null cancels. */
    fun ask(what: ManageConfirm?) =
        state.update { it.copy(confirm = what, message = if (what == null) it.message else null) }

    /** The confirmed write (HH-04, HH-06): its result is a message, or the listeners moving on. */
    fun confirm() {
        val current = state.value
        val what = current.confirm
        val householdId = current.householdId
        if (what == null || householdId == null || current.busy) return
        state.update { it.starting().copy(confirm = null, busy = true) }
        viewModelScope.launch {
            val result = connectivity.whenOnline { households.manage(what, householdId) }
            val message = if (result is ConnectionResult.Done) result.value else HouseholdMessage.NeedsConnection
            state.update { it.copy(busy = false, message = message) }
        }
    }

    fun revoke(code: String) {
        state.update { it.starting() }
        viewModelScope.launch {
            val result = connectivity.whenOnline { details.revokeInvite(code) }
            val revoked = result == ConnectionResult.Done(Revoking.Revoked)
            state.update {
                when {
                    revoked -> it.copy(invites = it.invites.filterNot { row -> row.code == code })
                    result == ConnectionResult.Done(Revoking.NoRoom) -> it.copy(message = HouseholdMessage.OutOfStorage)
                    result is ConnectionResult.Done -> it.copy(message = HouseholdMessage.RevokeFailed)
                    else -> it.copy(message = HouseholdMessage.NeedsConnection)
                }
            }
        }
    }
}

/** Keeps the typed household name of [state] for its account; before the user doc is read, the kept owner stays. */
private fun SavedStateHandle.keepName(state: HouseholdUiState) {
    if (state.newName.isEmpty()) {
        remove<String>(NAME_KEY)
        remove<String>(OWNER_KEY)
    } else {
        this[NAME_KEY] = state.newName
        if (state.myUid.isNotEmpty()) this[OWNER_KEY] = state.myUid
    }
}

/** A new call: the old message goes, and the next one is new even if it says the same. */
private fun HouseholdUiState.starting() = copy(message = null, attempt = attempt + 1)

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
        result.value == Membership.NoRoom -> HouseholdMessage.OutOfStorage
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
    /** Counts the calls, so the snackbar tells two equal messages apart. */
    val attempt: Int = 0,
    /** A new invite's code for the screen to share, then [HouseholdViewModel.used]. */
    val shareCode: String? = null,
    /** With [HouseholdMessage.InviteLimitReached]: when the invite window ends (epoch millis). */
    val inviteLimitResetsAt: Long? = null,
    /** The leave, remove, make owner or delete the user was asked to confirm. */
    val confirm: ManageConfirm? = null,
)

/** What the screen takes once: a new invite's code (the share sheet) and a message (the snackbar). */
enum class OneOff { ShareCode, Message }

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

    /** The rules refused the invite: a phone clock more than an hour ahead does that (HH-02.5). */
    InviteRefused,
    InviteLimitReached,
    RevokeFailed,
    TransferFirst,
    ManageFailed,

    /** The phone has too little free space for the change (M2-372.1.2), which was not made. */
    OutOfStorage,
}
