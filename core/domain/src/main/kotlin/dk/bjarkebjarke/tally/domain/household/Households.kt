package dk.bjarkebjarke.tally.domain.household

import java.time.Instant

/**
 * Create a household, invite to it, join it and leave it (HH-01, HH-02, HH-03, HH-05): the writes of PLAN 3.1 and the
 * invite's read, which the Firestore rules check. Each needs a connection (SYNC-03, OQ-22), so a screen runs it through
 * `Connectivity.whenOnline`: a read fails offline, and a write that loses the connection on the way stays queued, the
 * call waiting until it is sent (a cancelled call's write still goes out). A screen opens only for a verified user, so
 * a denied invite read or join is always HH-03's message.
 */
interface Households {
    /** HH-01: a household named [name], trimmed (the screen checked it with `Validation.name`), owned by the caller. */
    suspend fun create(name: String): Membership

    /** HH-02: a new single-use invite to [householdId], the caller's household: code, limit, refusal or failure. */
    suspend fun createInvite(householdId: String): InviteResult

    /** HH-03: the invite [code] from a link as the join screen shows it, with its own household name (P2). */
    suspend fun invite(code: String): InviteLookup

    /**
     * HH-03: joins the household of the invite [code] in one batch that uses the invite up (PLAN 3.1 Join). A caller
     * who is a member of it already is [Membership.Member] too, and the invite stays (M2-315).
     */
    suspend fun join(code: String): Membership

    /**
     * HH-05 Leave (PLAN 3.1) of [householdId] as a plain member: the caller's invites to it beyond the batch's
     * [LEAVE_BATCH_INVITES] deleted first in pages ([inviteDeletes]), then one batch (the own member doc, the rest of
     * the invites, the users-doc clear), then the app's household-name copy deleted (HH-06 household name). The
     * caller's lists shared with it are unshared before all that, and once more after the batch. One that loses the
     * connection ends as failed; its batch and unshares are not queued (M2-156.1.1).
     */
    suspend fun leave(householdId: String): Leaving

    /**
     * Remove member (PLAN 3.1) [target] from [householdId] as its owner: the target's invites to it beyond the batch's
     * [REMOVE_BATCH_INVITES] deleted first in pages ([inviteDeletes]), then one batch (the marker `removed/{target}`,
     * the target's member doc, the rest of the invites), then the marker deleted. A marker left behind is deleted at
     * the owner's next start ([SelfHealStep.deleteMarkersIn]).
     */
    suspend fun removeMember(
        householdId: String,
        target: String,
    ): Removal

    /**
     * Transfer ownership (PLAN 3.1) of [householdId] to [newOwner] as its owner, to a member read from the server: one
     * batch sets `ownerUid` to them and `createdBy` to null, the caller's role to member and theirs to owner. The
     * caller may then Leave.
     */
    suspend fun transferOwnership(
        householdId: String,
        newOwner: String,
    ): Transfer

    /**
     * Delete household (PLAN 3.1) [householdId] as its owner, read from the server: the soft delete (`deleted` true,
     * the name cleared, `createdBy` null), then the cleanup in pages (invites, removed markers, members), then the
     * owner's clear of `householdId` and the app's household-name copy deleted, with no HH-06 state. A cleanup or clear
     * that did not finish is resumed at the owner's next start or return to the app ([SelfHealStep.cleanUpIn]).
     */
    suspend fun deleteHousehold(householdId: String): Deletion
}

/** How a Delete household ended. */
sealed interface Deletion {
    /**
     * The household is a tombstone with its name cleared; its cleanup, the caller's `householdId` and the copy are
     * gone too, unless one of those writes failed (the owner's next start or return to the app resumes them).
     */
    data object Deleted : Deletion

    /**
     * The caller does not own the live household (a plain member, removed, or it was deleted already: its owner's
     * start resumes the cleanup). Nothing was written.
     */
    data object NotOwner : Deletion

    /** The phone has too little free space (`FreeSpace`, M2-372.1.2): looked at before the server is asked. */
    data object NoRoom : Deletion

    /** Signed out, or the read or the soft delete failed; the household may still be live. */
    data object Failed : Deletion
}

/** How a Transfer ownership ended. */
sealed interface Transfer {
    /** The new owner owns the household, with role owner; the caller is a plain member, with role member. */
    data object Transferred : Transfer

    /** The caller does not own the live household (a plain member, removed, or it was deleted). Nothing was written. */
    data object NotOwner : Transfer

    /** The new owner is the caller or not a member (never was, or left or was removed meanwhile). Nothing written. */
    data object NotTransferable : Transfer

    /** As [Deletion.NoRoom]. */
    data object NoRoom : Transfer

    /** Signed out, or a read or the batch failed; the household may still be owned by the caller. */
    data object Failed : Transfer
}

/** How a Remove member ended. */
sealed interface Removal {
    /**
     * The target's member doc and invites are gone; so is the marker, unless its delete failed (the owner's next start
     * deletes it).
     */
    data object Removed : Removal

    /**
     * The caller does not own the live household (a plain member, removed, or it was deleted). Nothing was written,
     * except the target's invites an earlier, denied try deleted in pages (a transfer during the removal).
     */
    data object NotOwner : Removal

    /**
     * The target is the owner or not a member (they left meanwhile). Nothing was written, except the target's invites
     * an earlier, denied try deleted in pages.
     */
    data object NotRemovable : Removal

    /** As [Deletion.NoRoom], and before each write: still a member, but some of their invites can be gone. */
    data object NoRoom : Removal

    /** Signed out, or a read or a write failed; the target may still be a member. */
    data object Failed : Removal
}

/** How a Leave ended. */
sealed interface Leaving {
    /** The member doc, the invites and `householdId` are gone. */
    data object Left : Leaving

    /**
     * The caller owns the household (`O(uid)`): they transfer it first (PLAN 3.1). Nothing was written, except the
     * caller's own invites an earlier, denied try deleted in pages (a transfer to them during the Leave).
     */
    data object Owner : Leaving

    /**
     * Not a member of the live household (removed, or it was deleted): the self-heal settles it. Nothing was written,
     * except the caller's own invites an earlier, denied try deleted in pages (a removal during the Leave).
     */
    data object NotMember : Leaving

    /**
     * As [Deletion.NoRoom], with nothing sent; and before each page of the caller's own invites: still a member, but
     * their lists are unshared and some of their invites can be gone.
     */
    data object NoRoom : Leaving

    /** Signed out, or a read or a write failed; the member doc and `householdId` may still be there. */
    data object Failed : Leaving
}

/** How a create or a join ended. */
sealed interface Membership {
    data class Member(
        val householdId: String,
    ) : Membership

    /**
     * One household per user (PLAN 3): the caller's `householdId` is set, stale or not, and is not the household this
     * call made or joins as a member ([Member], M2-315), so nothing was written.
     */
    data object AlreadyInHousehold : Membership

    /** HH-03: the invite is expired, used, revoked or never made, its creator left, or its household was deleted. */
    data object InviteUnusable : Membership

    /** As [Deletion.NoRoom] (M2-372.1.2.1). */
    data object NoRoom : Membership

    /** Signed out, no saved name (AUTH-12), or a read or the batch failed. */
    data object Failed : Membership
}

/** What the join screen shows for a code (HH-03). */
sealed interface InviteLookup {
    /** The rules let the caller read it and it has not expired; the join can still be refused (its creator left). */
    data class Open(
        val householdName: String,
    ) : InviteLookup

    /** Expired, used, revoked or never made, or its household was deleted: HH-03's message, and nothing to join. */
    data object Unusable : InviteLookup

    /** Signed out, or the server could not be asked. */
    data object Failed : InviteLookup
}

/**
 * Why a create or join is refused by these two fields of the caller's `users/{uid}`, or null when its batch may run
 * (M1-39.5): a set [householdId] stops it (one household per user), and so does a missing [name] (AUTH-12).
 */
fun membershipRefusal(
    householdId: String?,
    name: String?,
): Membership? =
    when {
        householdId != null -> Membership.AlreadyInHousehold
        name == null -> Membership.Failed
        else -> null
    }

/**
 * An invite the rules let the caller read, as the join screen shows it: open while [expiresAtMs] is after [nowMs] (the
 * phone's clock; the join's rule then checks the server's), with its stored [householdName] (P2). The rules deny the
 * read of a used, revoked or never-made code, so only the expiry is the app's to check.
 */
fun inviteLookup(
    householdName: String?,
    expiresAtMs: Long?,
    nowMs: Long,
): InviteLookup =
    if (householdName == null || expiresAtMs == null || expiresAtMs <= nowMs) {
        InviteLookup.Unusable
    } else {
        InviteLookup.Open(householdName)
    }

/**
 * What the household doc read before a Leave says (PLAN 3.1 Leave, `!O(uid)`): null when [uid] may leave, a live
 * household it does not own; otherwise how the Leave ends with nothing written.
 */
fun leaveRefusal(
    household: HouseholdState,
    uid: String,
): Leaving? =
    when (household) {
        is HouseholdState.Live -> if (household.ownerUid == uid) Leaving.Owner else null
        HouseholdState.Gone -> Leaving.NotMember
        HouseholdState.Failed -> Leaving.Failed
    }

/** The user's own member doc in a household as one read shows it; [joinedAt] is null in a doc without the field. */
data class OwnMember(
    val joinedAt: Instant?,
)

/**
 * Whether a write of the user's way out of [householdId] (PLAN 3.1 Leave, Delete household, the self-heal's unshare)
 * is still meant, by the docs read right before it (M2-156.1.1): the user's `householdId`, [current], names no other
 * household, and their own member doc there, [now], is gone or the one the way out began with, [then]. Another one
 * means they left and joined again on another device. Delete household and the self-heal read no member doc: both null.
 */
fun wayOutStands(
    householdId: String,
    current: String?,
    then: OwnMember? = null,
    now: OwnMember? = null,
): Boolean = (current ?: householdId) == householdId && (now == null || now == then)

/**
 * What the household doc read before a Remove member says (PLAN 3.1 Remove member, `O(uid)`, the target not the owner):
 * null when [uid] may remove [target] (who must still be a member, which the batch's rules check); otherwise how the
 * removal ends with nothing written.
 */
fun removalRefusal(
    household: HouseholdState,
    uid: String,
    target: String,
): Removal? =
    when (household) {
        is HouseholdState.Live -> {
            when {
                household.ownerUid != uid -> Removal.NotOwner
                target == uid -> Removal.NotRemovable
                else -> null
            }
        }

        HouseholdState.Gone -> {
            Removal.NotOwner
        }

        HouseholdState.Failed -> {
            Removal.Failed
        }
    }

/**
 * What the household doc read before a Transfer ownership says (PLAN 3.1 Transfer ownership, `O(uid)`): null when [uid]
 * may hand it to [newOwner] (who must be a member, which the client reads and the batch's rules check); otherwise how
 * the transfer ends with nothing written.
 */
fun transferRefusal(
    household: HouseholdState,
    uid: String,
    newOwner: String,
): Transfer? =
    when (household) {
        is HouseholdState.Live -> {
            when {
                household.ownerUid != uid -> Transfer.NotOwner
                newOwner == uid -> Transfer.NotTransferable
                else -> null
            }
        }

        HouseholdState.Gone -> {
            Transfer.NotOwner
        }

        HouseholdState.Failed -> {
            Transfer.Failed
        }
    }

/**
 * What the household doc read before a Delete household says (PLAN 3.1 Delete household, `O(uid)`): null when [uid]
 * owns the live household; otherwise how the deletion ends with nothing written.
 */
fun deletionRefusal(
    household: HouseholdState,
    uid: String,
): Deletion? =
    when (household) {
        is HouseholdState.Live -> if (household.ownerUid == uid) null else Deletion.NotOwner
        HouseholdState.Gone -> Deletion.NotOwner
        HouseholdState.Failed -> Deletion.Failed
    }

/**
 * The tries of a Leave, a Remove member, a Transfer ownership or a Delete household, and of an unshare of the user's
 * own lists ([triesUntilAllowed]); each denied one re-reads.
 */
const val WRITE_ATTEMPTS = 3

/**
 * [attempt], a Leave's, a Remove member's, a Transfer ownership's or a Delete household's try, until it ends or
 * [WRITE_ATTEMPTS] were made: null is a denied write (one of the invites it deletes gone meanwhile: revoked, used by a
 * join or cleaned up; or the household or the target changed), so the next try re-reads the household and the
 * invites (PLAN 3.1 Expired invites); [failed] once every try was denied.
 */
suspend fun <T : Any> writeTries(
    failed: T,
    attempt: suspend () -> T?,
): T = (1..WRITE_ATTEMPTS).firstNotNullOfOrNull { attempt() } ?: failed

/**
 * M2-173.1 (#873): [attempt], an unshare that queries the user's own lists and sends its pages, until it answers null
 * (done) or [WRITE_ATTEMPTS] were made; then the last denial. A list deleted after the query denies its whole page, and
 * the next try's query no longer has it. What [attempt] throws ends the tries at once.
 */
suspend fun <E : Any> triesUntilAllowed(attempt: suspend () -> E?): E? {
    var denied: E? = null
    repeat(WRITE_ATTEMPTS) { denied = attempt() ?: return null }
    return denied
}

/**
 * Whether a denied page of the owner's unshare in Remove member (PLAN 3.1, M2-147) ends it, so that the marker is
 * deleted: the person is a [memberAgain] of the live household, or it was deleted. Otherwise a list changed after the
 * query (its creator unshared or deleted it), or the [household] doc is not readable, and the lists are queried again.
 */
fun unshareEnds(
    household: HouseholdState,
    memberAgain: Boolean,
): Boolean =
    when (household) {
        is HouseholdState.Live -> memberAgain
        HouseholdState.Gone -> true
        HouseholdState.Failed -> false
    }

/** The at most this many of the leaver's invite deletes that go in the Leave batch (ADR 0002 (e)). */
const val LEAVE_BATCH_INVITES = 8

/** The at most this many of the removed member's invite deletes that go in the Remove member batch (ADR 0002 (e)). */
const val REMOVE_BATCH_INVITES = 6

/**
 * The most deletes in one page (ADR 0002 (e)): the invites before a Leave or Remove member batch, and the owner's
 * leftover removed markers.
 */
const val INVITE_PAGE = 10

/** The most own-list unshares in one page (PLAN 3.1 Leave, self-heal order; ADR 0002 (e): no call, 1 margin each). */
const val UNSHARE_PAGE = 10

/** The most unshares of a removed member's lists in one page, by the owner (PLAN 3.1 Remove member; M2 plan L10). */
const val REMOVE_UNSHARE_PAGE = 6

/** The invite codes a batch deletes, split: the [pages] deleted first, then the ones [inBatch]. */
data class InviteDeletes(
    val pages: List<List<String>>,
    val inBatch: List<String>,
)

/** [codes], at most [batchLimit] of them in the batch and the rest in pages of up to [INVITE_PAGE] (ADR 0002 (e)). */
fun inviteDeletes(
    codes: List<String>,
    batchLimit: Int,
): InviteDeletes {
    val paged = codes.size - batchLimit.coerceIn(0, codes.size)
    return InviteDeletes(codes.take(paged).chunked(INVITE_PAGE), codes.drop(paged))
}

/** What [Households.createInvite] answers (HH-02, the invite cap of M2-15). */
sealed interface InviteResult {
    data class Created(
        val code: String,
    ) : InviteResult

    /** The household's [Invites.CAP] invites are made in a live window, which ends at [resetsAtMs] (epoch millis). */
    data class LimitReached(
        val resetsAtMs: Long,
    ) : InviteResult

    /**
     * The rules refused the invite's write and the limit is not the reason: the app may be too old for them (HH-02.4).
     * A refused read is [Failed].
     */
    data object Refused : InviteResult

    /** As [Deletion.NoRoom]. */
    data object NoRoom : InviteResult

    data object Failed : InviteResult
}
