package dk.bjarkebjarke.tally.data.household

import dk.bjarkebjarke.tally.domain.household.Households
import dk.bjarkebjarke.tally.domain.household.InviteResult

/** The code of a created invite, null for a limit or a failure: the emulator tests that only need the code. */
internal suspend fun Households.inviteCode(householdId: String): String? =
    (createInvite(householdId) as? InviteResult.Created)?.code
