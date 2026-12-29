package dk.bjarkebjarke.tally.domain.list

import java.time.Instant

/**
 * Whether a share on its way is still of the private list that its creator shared (M2-333). [now] is the server's list,
 * read for the share; null when it is gone. An answer that came [inTime] counts as it is: a stop sharing made on
 * another device in those seconds is undone (accepted, PLAN 3.1). A later one only counts while the list did not change
 * since it was [shown], as every change moves its time. A null [shown]: a change of this phone was unsent then.
 */
fun shareStands(
    shown: Instant?,
    now: TallyList?,
    inTime: Boolean,
): Boolean {
    val private = now != null && now.sharedWith == null && !now.deleting && now.editable
    return private && (inTime || shown == now.updatedAt)
}

/**
 * Whether [uid]'s own list is as asked already (M2-335), as after a first try that landed and whose answer was lost:
 * private, or for a [share] shared with [householdId], the household they are in; not with another one. [now] and
 * [householdId] are the server's, never the phone's copy: it could say private while the others still have the list.
 */
fun isAsAsked(
    now: TallyList?,
    uid: String,
    share: Boolean,
    householdId: String?,
): Boolean {
    val own = now != null && now.createdBy == uid && !now.deleting
    val wanted = if (share) householdId else null
    return own && now.sharedWith == wanted && (wanted != null || !share)
}
