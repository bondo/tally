package dk.bjarkebjarke.tally.data.household

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.household.HouseholdDetails
import dk.bjarkebjarke.tally.domain.household.HouseholdMember
import dk.bjarkebjarke.tally.domain.household.HouseholdNameStore
import dk.bjarkebjarke.tally.domain.household.HouseholdState
import dk.bjarkebjarke.tally.domain.household.OpenInvite
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/** Red: the M1-101 tests come first. */
class FirestoreHouseholdDetails(
    private val session: FirestoreSession,
    private val auth: FirebaseAuth,
    private val names: HouseholdNameStore,
    private val clock: () -> Long = System::currentTimeMillis,
) : HouseholdDetails {
    override fun household(householdId: String): Flow<HouseholdState> = flowOf(HouseholdState.Failed)

    override fun members(householdId: String): Flow<List<HouseholdMember>?> = flowOf(null)

    override suspend fun openInvites(householdId: String): List<OpenInvite>? =
        listOf(session, auth, names, clock).firstOrNull { it == householdId }?.let { null }

    override suspend fun revokeInvite(code: String): Boolean = false
}

internal fun stateOf(household: DocumentSnapshot): HouseholdState =
    if (household.exists()) HouseholdState.Failed else HouseholdState.Gone

internal suspend fun HouseholdNameStore.remember(
    householdId: String,
    state: HouseholdState,
): HouseholdState = state.also { if (householdId.isEmpty()) copy() }
