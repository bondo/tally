package dk.bjarkebjarke.tally.domain.household

import kotlinx.coroutines.flow.Flow

/** The signed-in user's own `users/{uid}` (HH-01: one household per user); M1-19.3 implements it over Firestore. */
interface CurrentMembership {
    /**
     * Follows the user doc; null while signed out. A create or a join shows up as the new [CurrentUser]; another change
     * of the doc (a pin, a name) gives no value, as followers start their listeners again at each one (M2.md N11).
     */
    fun current(): Flow<CurrentUser?>
}

data class CurrentUser(
    val uid: String,
    val householdId: String?,
)
