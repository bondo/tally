package dk.bjarkebjarke.tally.household

import dk.bjarkebjarke.tally.domain.household.HouseholdDetails
import dk.bjarkebjarke.tally.domain.household.HouseholdState
import dk.bjarkebjarke.tally.domain.start.HouseholdNotices
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch

/**
 * [details] as the screens read them (M2-117, review D-01): a household read that ends [HouseholdState.Gone] (refused,
 * or a tombstone) asks [notices] to check again. The check runs in [scope], the application's, so it neither holds up
 * the screen's state nor ends with the screen.
 */
class RefusalCheckedDetails(
    private val details: HouseholdDetails,
    private val notices: HouseholdNotices,
    private val scope: CoroutineScope,
) : HouseholdDetails by details {
    override fun household(householdId: String): Flow<HouseholdState> =
        details.household(householdId).onEach {
            if (it == HouseholdState.Gone) scope.launch { notices.recheck(householdRefused = true) }
        }
}
