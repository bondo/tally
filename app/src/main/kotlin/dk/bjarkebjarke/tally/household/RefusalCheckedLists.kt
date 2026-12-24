package dk.bjarkebjarke.tally.household

import dk.bjarkebjarke.tally.domain.list.Lists
import dk.bjarkebjarke.tally.domain.start.HouseholdNotices
import kotlinx.coroutines.CoroutineScope

/** [lists] for the screens (M2-269.1). */
class RefusalCheckedLists(
    private val lists: Lists,
    val notices: HouseholdNotices,
    val scope: CoroutineScope,
) : Lists by lists
