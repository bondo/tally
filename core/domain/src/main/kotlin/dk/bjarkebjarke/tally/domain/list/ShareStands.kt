package dk.bjarkebjarke.tally.domain.list

import java.time.Instant

/** Whether a share on its way is still of the list that its creator shared (M2-333). */
fun shareStands(
    updatedAt: Instant?,
    now: TallyList?,
): Boolean = updatedAt == now?.updatedAt
