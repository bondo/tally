package dk.bjarkebjarke.tally.domain.household

import kotlinx.coroutines.flow.Flow
import java.time.Instant

/**
 * The household screen's reads and revoke (M1-101 for M1-19; PLAN 3.1 Reads, HH-02, Expired invites). The two
 * listeners show the cached docs offline; the other calls need a connection, so the screen runs them through
 * `Connectivity.whenOnline`, as for [Households].
 */
interface HouseholdDetails {
    /**
     * The household doc [householdId] as its listener sees it (PLAN 3.1 Reads); each live one is saved as the app's
     * [HouseholdNameCopy] (HH-06 household name). A refused read ends it with [HouseholdState.Gone], any other error
     * with [HouseholdState.Failed].
     */
    fun household(householdId: String): Flow<HouseholdState>

    /** The members of [householdId] as their listener sees them, or null once the read is refused or fails. */
    fun members(householdId: String): Flow<List<HouseholdMember>?>

    /**
     * When the household screen opens (PLAN 3.1 Expired invites): the caller's invites to [householdId], the owner's
     * all of the household's, with the expired ones deleted; the open ones, or null when it failed.
     */
    suspend fun openInvites(householdId: String): List<OpenInvite>?

    /** HH-02: deletes the invite [code], as its creator or the owner. */
    suspend fun revokeInvite(code: String): Revoking
}

/** How a revoke of an invite ended. */
enum class Revoking {
    Revoked,

    /** The phone has too little free space (`FreeSpace`, M2-372.1.2): nothing was sent. */
    NoRoom,

    /** Signed out, refused or failed. */
    Failed,
}

/** The household doc as M1-19's screen shows it (PLAN 3.1 Reads). */
sealed interface HouseholdState {
    /** The live household, with its name and its owner: `ownerUid` is the source of truth, a member's role a copy. */
    data class Live(
        val name: String,
        val ownerUid: String,
    ) : HouseholdState

    /** A tombstone, or the rules refuse the read (removed, or no member): the self-heal (M1-102) settles the rest. */
    data object Gone : HouseholdState

    /** Signed out, the read failed, or the doc lacks its fields (the rules' field validation allows none). */
    data object Failed : HouseholdState
}

/**
 * A member doc as the household screen lists it (P9: the `displayName` copied when they joined). [joinedAt]: the
 * server's time of the join, which the log of changes names by (M3.md H19); null while the phone does not know it.
 */
data class HouseholdMember(
    val uid: String,
    val displayName: String,
    val joinedAt: Instant? = null,
)

/** An invite the caller may revoke (HH-02): their own, or as the owner any of the household's. */
data class OpenInvite(
    val code: String,
    val createdBy: String,
    val expiresAtMs: Long,
)

/**
 * The app's own copy of the live household's id and name (PLAN 3.1 HH-06 household name): the HH-06 dialog cannot take
 * the name from the tombstone, whose name is cleared.
 */
data class HouseholdNameCopy(
    val householdId: String,
    val name: String,
)

/**
 * App-private storage for the one [HouseholdNameCopy]. M1-101 saves it at every read of the live household doc, which
 * replaces a copy of another household; M1-102 reads it for the notices and deletes it (PLAN 3.1 HH-06 household name).
 */
interface HouseholdNameStore {
    suspend fun copy(): HouseholdNameCopy?

    suspend fun save(copy: HouseholdNameCopy)

    /** Deletes the copy, if there is one; false when it could not (the copy may still be there). */
    suspend fun delete(): Boolean
}

/**
 * A household doc's fields as the screen shows them: live with its [name] and [ownerUid] while [deleted] is false, gone
 * for a tombstone, and failed for a doc without those fields (the rules' field validation allows none).
 */
fun householdState(
    deleted: Boolean?,
    name: String?,
    ownerUid: String?,
): HouseholdState =
    when {
        deleted == true -> HouseholdState.Gone
        deleted == false && !name.isNullOrEmpty() && ownerUid != null -> HouseholdState.Live(name, ownerUid)
        else -> HouseholdState.Failed
    }

/**
 * The [invites] split at [nowMs], the phone's clock (PLAN 3.1 Expired invites), as the join screen counts them
 * ([inviteLookup]): open while it expires after now, else expired. In the order given.
 */
fun splitAtExpiry(
    invites: List<OpenInvite>,
    nowMs: Long,
): Pair<List<OpenInvite>, List<OpenInvite>> = invites.partition { it.expiresAtMs > nowMs }
