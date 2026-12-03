package dk.bjarkebjarke.tally.domain.household

import kotlinx.coroutines.flow.Flow

/**
 * The signed-in user's own `users/{uid}` as the household screen needs it (HH-01: one household per user): [uid] and
 * the [householdId] that is set once they are in one. Implemented over Firestore by M1-19.3, until then a test's fake.
 */
interface CurrentMembership {
    /** Follows the user doc; null while signed out. A create or a join shows up here as the new [CurrentUser]. */
    fun current(): Flow<CurrentUser?>
}

data class CurrentUser(
    val uid: String,
    val householdId: String?,
)
