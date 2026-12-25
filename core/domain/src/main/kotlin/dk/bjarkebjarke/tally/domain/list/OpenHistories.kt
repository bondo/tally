package dk.bjarkebjarke.tally.domain.list

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.updateAndGet

/**
 * The [OpenHistory] of each open list (M3-04.1), by its id: from its first [begin] till its screen closes it ([end]) or
 * the user signs out ([clear]), so also while the list is not read, as after 5 s in the background.
 */
class OpenHistories {
    private val all = MutableStateFlow<Map<String, OpenHistory>>(emptyMap())

    /** [listId]'s history of the user [me], a new one unless it has one. */
    fun begin(
        me: String,
        listId: String,
    ): OpenHistory =
        all
            .updateAndGet { if (it[listId]?.me == me) it else it + (listId to OpenHistory(me)) }
            .getValue(listId)

    /** [listId]'s history of the user [me]; null when it has none, as when nobody is signed in. */
    fun of(
        me: String?,
        listId: String,
    ): OpenHistory? = all.value[listId]?.takeIf { it.me == me }

    /** [listId]'s history is forgotten; a tap that waits on it goes on ([StepWaits.end]) and finds none. */
    fun end(listId: String) {
        all.getAndUpdate { it - listId }[listId]?.waits?.end()
    }

    /** [end] of every history. */
    fun clear() {
        all.getAndUpdate { emptyMap() }.values.forEach { it.waits.end() }
    }

    /** [OpenHistory.offered] of the history [listId] has, neither while it has none. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun offered(listId: String): Flow<StepsOffered> =
        all
            .map { it[listId] }
            .distinctUntilChanged()
            .flatMapLatest { it?.offered ?: flowOf(StepsOffered()) }
            .distinctUntilChanged()
}
