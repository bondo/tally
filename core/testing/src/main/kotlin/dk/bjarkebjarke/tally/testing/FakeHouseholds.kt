package dk.bjarkebjarke.tally.testing

import dk.bjarkebjarke.tally.domain.household.CurrentMembership
import dk.bjarkebjarke.tally.domain.household.CurrentUser
import dk.bjarkebjarke.tally.domain.household.Deletion
import dk.bjarkebjarke.tally.domain.household.HouseholdDetails
import dk.bjarkebjarke.tally.domain.household.HouseholdMember
import dk.bjarkebjarke.tally.domain.household.HouseholdState
import dk.bjarkebjarke.tally.domain.household.Households
import dk.bjarkebjarke.tally.domain.household.InviteLookup
import dk.bjarkebjarke.tally.domain.household.InviteResult
import dk.bjarkebjarke.tally.domain.household.Leaving
import dk.bjarkebjarke.tally.domain.household.Membership
import dk.bjarkebjarke.tally.domain.household.OpenInvite
import dk.bjarkebjarke.tally.domain.household.Removal
import dk.bjarkebjarke.tally.domain.household.Revoking
import dk.bjarkebjarke.tally.domain.household.Transfer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

/** A [CurrentMembership] the test moves by setting [user]. */
class FakeCurrentMembership : CurrentMembership {
    private val flow = MutableStateFlow<CurrentUser?>(CurrentUser("sam", null))
    var user: CurrentUser? by flow::value

    /** How many listen to [current] now. */
    val listeners: Int get() = flow.subscriptionCount.value

    override fun current(): Flow<CurrentUser?> = flow
}

/** [Households] that answer what the test set and record each call; a successful create moves [membership]. */
class FakeHouseholds(
    private val membership: FakeCurrentMembership? = null,
) : Households {
    val created = mutableListOf<String>()
    val invitesMade = mutableListOf<String>()
    var createResult: Membership = Membership.Member("h1")
    var inviteResult: InviteResult = InviteResult.Created("h1_secret")

    /** HH-03: what [invite] and [join] answer, and the codes they were asked about. */
    var lookup: InviteLookup = InviteLookup.Open("Vestergade 12")
    var joinResult: Membership = Membership.Member("h1")
    val looked = mutableListOf<String>()
    val joined = mutableListOf<String>()

    /** While set, create, createInvite and join wait for it after recording the call (a double tap). */
    var gate: CompletableDeferred<Unit>? = null

    /** A create's or join's local write shows the household at once, before the commit [gate] stands for (#724). */
    var localWriteFirst = false

    override suspend fun create(name: String): Membership {
        created += name
        val result = createResult

        fun showHousehold() {
            val id = (result as? Membership.Member)?.householdId
            if (id != null) membership?.let { it.user = it.user?.copy(householdId = id) }
        }
        if (localWriteFirst) showHousehold()
        gate?.await()
        if (!localWriteFirst) showHousehold()
        return result
    }

    override suspend fun createInvite(householdId: String): InviteResult {
        invitesMade += householdId
        gate?.await()
        return inviteResult
    }

    override suspend fun invite(code: String): InviteLookup {
        looked += code
        return lookup
    }

    override suspend fun join(code: String): Membership {
        joined += code
        val result = joinResult

        fun showHousehold() {
            val id = (result as? Membership.Member)?.householdId
            if (id != null) membership?.let { it.user = it.user?.copy(householdId = id) }
        }
        if (localWriteFirst) showHousehold()
        gate?.await()
        if (!localWriteFirst) showHousehold()
        return result
    }

    /** Each manage call is recorded and answers the result the test set (Failed by default). */
    val calls = mutableListOf<String>()
    var leaveResult: Leaving = Leaving.Failed
    var deleteResult: Deletion = Deletion.Failed
    var removeResult: Removal = Removal.Failed
    var transferResult: Transfer = Transfer.Failed

    override suspend fun removeMember(
        householdId: String,
        target: String,
    ): Removal {
        calls += "remove $householdId $target"
        gate?.await()
        return removeResult
    }

    override suspend fun transferOwnership(
        householdId: String,
        newOwner: String,
    ): Transfer {
        calls += "transfer $householdId $newOwner"
        gate?.await()
        return transferResult
    }

    override suspend fun leave(householdId: String): Leaving {
        calls += "leave $householdId"
        gate?.await()
        if (leaveResult == Leaving.Left) membership?.let { it.user = it.user?.copy(householdId = null) }
        return leaveResult
    }

    override suspend fun deleteHousehold(householdId: String): Deletion {
        calls += "delete $householdId"
        gate?.await()
        if (deleteResult == Deletion.Deleted) membership?.let { it.user = it.user?.copy(householdId = null) }
        return deleteResult
    }
}

/** [HouseholdDetails] over state the test sets; [revoked] records the codes, [revokeResult] is the answer. */
class FakeHouseholdDetails : HouseholdDetails {
    val household = MutableStateFlow<HouseholdState>(HouseholdState.Live("Vestergade 12", "sam"))
    val members = MutableStateFlow<List<HouseholdMember>?>(emptyList())
    var invites: List<OpenInvite>? = emptyList()
    val openedFor = mutableListOf<String>()
    val revoked = mutableListOf<String>()
    var revokeResult = Revoking.Revoked

    /** Flows the next [household] calls return, one each (listeners that ended on a first error), then [household]. */
    val scripted = ArrayDeque<Flow<HouseholdState>>()
    var listens = 0

    override fun household(householdId: String): Flow<HouseholdState> {
        listens++
        return scripted.removeFirstOrNull() ?: household
    }

    /** Flows the next [members] calls return, one each, then [members]. */
    val scriptedMembers = ArrayDeque<Flow<List<HouseholdMember>?>>()
    var memberListens = 0

    override fun members(householdId: String): Flow<List<HouseholdMember>?> {
        memberListens++
        return scriptedMembers.removeFirstOrNull() ?: members
    }

    /** Answers of the next [openInvites] calls, one each (null: the read failed), then [invites]. */
    val scriptedInvites = ArrayDeque<List<OpenInvite>?>()

    /** The next openInvites call reads [invites] at once and then waits for it (a slow read). */
    var openGate: CompletableDeferred<Unit>? = null

    override suspend fun openInvites(householdId: String): List<OpenInvite>? {
        openedFor += householdId
        val read = if (scriptedInvites.isEmpty()) invites else scriptedInvites.removeFirst()
        openGate?.also { openGate = null }?.await()
        return read
    }

    override suspend fun revokeInvite(code: String): Revoking {
        revoked += code
        if (revokeResult == Revoking.Revoked) invites = invites?.filterNot { it.code == code }
        return revokeResult
    }
}
