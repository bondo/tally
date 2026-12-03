package dk.bjarkebjarke.tally.testing

import dk.bjarkebjarke.tally.domain.household.CurrentMembership
import dk.bjarkebjarke.tally.domain.household.CurrentUser
import dk.bjarkebjarke.tally.domain.household.HouseholdDetails
import dk.bjarkebjarke.tally.domain.household.HouseholdMember
import dk.bjarkebjarke.tally.domain.household.HouseholdState
import dk.bjarkebjarke.tally.domain.household.Households
import dk.bjarkebjarke.tally.domain.household.InviteLookup
import dk.bjarkebjarke.tally.domain.household.Membership
import dk.bjarkebjarke.tally.domain.household.OpenInvite
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

/** A [CurrentMembership] the test moves by setting [user]. */
class FakeCurrentMembership(
    user: CurrentUser? = CurrentUser("sam", null),
) : CurrentMembership {
    private val flow = MutableStateFlow(user)
    var user: CurrentUser?
        get() = flow.value
        set(value) {
            flow.value = value
        }

    override fun current(): Flow<CurrentUser?> = flow
}

/** [Households] that answer what the test set and record each call; a successful create moves [membership]. */
class FakeHouseholds(
    private val membership: FakeCurrentMembership? = null,
) : Households {
    val created = mutableListOf<String>()
    val invitesMade = mutableListOf<String>()
    var createResult: Membership = Membership.Member("h1")
    var inviteResult: String? = "h1_secret"

    /** While set, create and createInvite record the call and then wait for it (a double tap arrives meanwhile). */
    var gate: CompletableDeferred<Unit>? = null

    override suspend fun create(name: String): Membership {
        created += name
        gate?.await()
        val result = createResult
        if (result is Membership.Member) membership?.let { it.user = it.user?.copy(householdId = result.householdId) }
        return result
    }

    override suspend fun createInvite(householdId: String): String? {
        invitesMade += householdId
        gate?.await()
        return inviteResult
    }

    override suspend fun invite(code: String): InviteLookup = InviteLookup.Failed

    override suspend fun join(code: String): Membership = Membership.Failed
}

/** [HouseholdDetails] over state the test sets; [revoked] records the codes, [revokeResult] is the answer. */
class FakeHouseholdDetails : HouseholdDetails {
    val household = MutableStateFlow<HouseholdState>(HouseholdState.Live("Vestergade 12", "sam"))
    val members = MutableStateFlow<List<HouseholdMember>?>(emptyList())
    var invites: List<OpenInvite>? = emptyList()
    val openedFor = mutableListOf<String>()
    val revoked = mutableListOf<String>()
    var revokeResult = true

    override fun household(householdId: String): Flow<HouseholdState> = household

    override fun members(householdId: String): Flow<List<HouseholdMember>?> = members

    override suspend fun openInvites(householdId: String): List<OpenInvite>? {
        openedFor += householdId
        return invites
    }

    override suspend fun revokeInvite(code: String): Boolean {
        revoked += code
        if (revokeResult) invites = invites?.filterNot { it.code == code }
        return revokeResult
    }
}
