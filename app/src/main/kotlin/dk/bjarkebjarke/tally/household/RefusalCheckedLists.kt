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
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch

/**
 * [lists] for the screens (M2-269.1, LIST-01.15): a failed read of the household's lists asks [notices] to check the
 * membership, once for each collection's failure, in [scope], the application's. While that check runs, a `partial`
 * overview says `checking`, also one of a later collection that so far has only the phone's copy. A failure with no
 * list to show is a null overview and asks for nothing here: the members read asks (`RefusalCheckedDetails`).
 */
class RefusalCheckedLists(
    private val lists: Lists,
    private val notices: HouseholdNotices,
    private val scope: CoroutineScope,
) : Lists by lists {
    @Volatile
    private var check: Job? = null // the last check asked for

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun overview(): Flow<ListsOverview?> =
        flow {
            var asked = false
            emitAll(
                lists
                    .overview()
                    .onEach { overview ->
                        if (overview?.householdFailed == true && !asked) {
                            check = scope.launch { notices.recheck(householdRefused = true) }
                        }
                        // A null overview says nothing about the household's read.
                        asked = overview?.householdFailed ?: asked
                    }.transformLatest { overview ->
                        val running = check
                        if (overview?.partial == true && running?.isActive == true) {
                            emit(overview.copy(checking = true))
                            running.join()
                        }
                        emit(overview)
                    },
            )
        }
}
