package dk.bjarkebjarke.tally.household

import dk.bjarkebjarke.tally.domain.household.HouseholdDetails
import dk.bjarkebjarke.tally.domain.household.HouseholdMember
import dk.bjarkebjarke.tally.domain.household.HouseholdState
import dk.bjarkebjarke.tally.domain.start.HouseholdNotices
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch

/**
 * [details] for the screens (M2-117): a household read that ends [HouseholdState.Gone], or a refused or failed members
 * read (all the home reads), asks [notices] to check again, in [scope], the application's.
 */
class RefusalCheckedDetails(
    private val details: HouseholdDetails,
    private val notices: HouseholdNotices,
    private val scope: CoroutineScope,
) : HouseholdDetails by details {
    override fun household(householdId: String): Flow<HouseholdState> =
        details.household(householdId).onEach { if (it == HouseholdState.Gone) check() }

    override fun members(householdId: String): Flow<List<HouseholdMember>?> =
        details.members(householdId).onEach { if (it == null) check() }

    private fun check() {
        scope.launch { notices.recheck(householdRefused = true) }
    }
}
