package dk.bjarkebjarke.tally.testing

import dk.bjarkebjarke.tally.domain.list.ItemFilter
import dk.bjarkebjarke.tally.domain.list.LastOpenedStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

/** The last-opened times (M2-26) and filters (M2-170) in memory; [steps] gets "clearLastOpened". */
class FakeLastOpenedStore(
    initial: Map<String, Long> = emptyMap(),
    var writeFails: Boolean = false,
    var deleteFails: Boolean = false,
    val steps: MutableList<String> = mutableListOf(),
) : LastOpenedStore {
    private val flow = MutableStateFlow(initial)
    var times: Map<String, Long> by flow::value

    var filters: Map<String, ItemFilter> = emptyMap()

    override suspend fun all() = times

    override fun times(): Flow<Map<String, Long>> = flow

    override suspend fun save(
        listId: String,
        atMs: Long,
    ): Boolean {
        if (!writeFails) times = times + (listId to atMs)
        return !writeFails
    }

    override suspend fun filter(listId: String): ItemFilter = filters[listId] ?: ItemFilter.ALL

    override suspend fun saveFilter(
        listId: String,
        filter: ItemFilter,
    ): Boolean {
        if (!writeFails) filters = filters + (listId to filter)
        return !writeFails
    }

    override suspend fun retain(visible: Set<String>): Boolean {
        if (!writeFails) {
            times = times.filterKeys { it in visible }
            filters = filters.filterKeys { it in visible }
        }
        return !writeFails
    }

    override suspend fun clear(): Boolean {
        steps += "clearLastOpened"
        if (!deleteFails) {
            times = emptyMap()
            filters = emptyMap()
        }
        return !deleteFails
    }
}
