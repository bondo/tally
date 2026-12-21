package dk.bjarkebjarke.tally.domain.household

import dk.bjarkebjarke.tally.domain.start.HouseholdNotices
import kotlinx.coroutines.CoroutineScope

class RefusalCheckedDetails(
    val details: HouseholdDetails,
    val notices: HouseholdNotices,
    val scope: CoroutineScope,
) : HouseholdDetails by details
