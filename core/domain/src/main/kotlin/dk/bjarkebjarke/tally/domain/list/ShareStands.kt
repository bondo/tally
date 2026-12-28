package dk.bjarkebjarke.tally.domain.list

import java.time.Instant

/** Stub. */
fun shareStands(
    shown: Instant?,
    now: TallyList?,
    inTime: Boolean,
): Boolean = inTime && now != null && now.sharedWith == null && !now.deleting && shown == now.updatedAt

/** Stub. */
fun isAsAsked(
    now: TallyList?,
    uid: String,
    share: Boolean,
    householdId: String?,
): Boolean = now?.createdBy == uid && share && now.sharedWith == householdId
