package dk.bjarkebjarke.tally.domain.start

import kotlinx.coroutines.flow.Flow

/** START-01: whether this app version is too old to run. M1-27 implements it; until then nothing blocks the start. */
fun interface UpdateGate {
    fun updateRequired(): Flow<Boolean>
}

/** AUTH-06: whether the signed-in account's email is verified. M1-129 implements it. Asked while signed in. */
fun interface EmailVerification {
    fun verified(): Flow<Boolean>
}

/** AUTH-12: whether the user has a saved name (`users/{uid}.name`, P9), over Firestore (M1-39.1). Asked signed in. */
fun interface NameState {
    fun saved(): Flow<Boolean>
}

/** HH-06: a self-heal notice not yet seen, `null` while there is none. M1-102 implements it. Asked while signed in. */
interface HouseholdNotices {
    fun pending(): Flow<HouseholdNotice?>

    /** The signed-in user's pending notice as it stands (LIST-01.15): unlike [pending] it runs no check. */
    val held: Flow<HouseholdNotice?>

    /**
     * The user has seen [notice] (M1-21's dialog): it ends, and the self-heal's writes run (M1-102) if a new check
     * still gives it (M2-156). If the check gives another one, that arrives at [pending]. Does nothing when [notice] is
     * no longer the pending one: a second tap on a dialog that is leaving the screen.
     */
    suspend fun acknowledge(notice: HouseholdNotice)

    /**
     * Checks again (M2-117): the app came to the front, or [householdRefused]. A notice arrives at [pending]. At the
     * front it also ends the user's own Delete household that lost the connection (M2-156.1.1).
     */
    suspend fun recheck(householdRefused: Boolean = false)
}

/**
 * A self-heal notice (PLAN 3.1, P8) with the household name from the app's own copy, or null when the copy is of
 * another household or there is none (the text without the name).
 */
sealed interface HouseholdNotice {
    val householdName: String?

    data class Removed(
        override val householdName: String?,
    ) : HouseholdNotice

    data class HouseholdDeleted(
        override val householdName: String?,
    ) : HouseholdNotice
}
