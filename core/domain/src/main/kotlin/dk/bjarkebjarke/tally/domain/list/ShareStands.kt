package dk.bjarkebjarke.tally.domain.list

import java.time.Instant

/**
 * Whether a share on its way is still of the private list that its creator shared (M2-333). [now] is the server's list,
 * null when it is gone. Every change moves the list's time, [updatedAt] when it was read for the share. A null one: a
 * change of this phone was unsent then, and the list only has to be private and not being deleted still.
 */
fun shareStands(
    updatedAt: Instant?,
    now: TallyList?,
): Boolean = now != null && now.sharedWith == null && !now.deleting && (updatedAt == null || updatedAt == now.updatedAt)
