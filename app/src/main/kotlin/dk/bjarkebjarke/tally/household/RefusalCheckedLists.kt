package dk.bjarkebjarke.tally.household

import dk.bjarkebjarke.tally.domain.list.Lists
import dk.bjarkebjarke.tally.domain.list.ListsOverview
import dk.bjarkebjarke.tally.domain.start.HouseholdNotices
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch

/**
 * [lists] for the screens (M2-269.1, LIST-01.15): a failed read of the household's lists asks [notices] to check the
 * membership, once for each collection's failure, in [scope], the application's, and the overview says `checking` until
 * that check has ended.
 */
class RefusalCheckedLists(
    private val lists: Lists,
    private val notices: HouseholdNotices,
    private val scope: CoroutineScope,
) : Lists by lists {
    @OptIn(ExperimentalCoroutinesApi::class)
    override fun overview(): Flow<ListsOverview?> =
        flow {
            var check: Job? = null
            emitAll(
                lists
                    .overview()
                    .map { overview ->
                        check =
                            if (overview?.householdFailed == true) {
                                check ?: scope.launch { notices.recheck(householdRefused = true) }
                            } else {
                                null
                            }
                        overview to check
                    }.transformLatest { (overview, running) ->
                        if (running?.isActive == true) {
                            emit(overview?.copy(checking = true))
                            running.join()
                        }
                        emit(overview)
                    },
            )
        }
}
