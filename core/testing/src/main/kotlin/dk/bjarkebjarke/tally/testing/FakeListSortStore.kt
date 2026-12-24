package dk.bjarkebjarke.tally.testing

import dk.bjarkebjarke.tally.domain.list.ListSort
import dk.bjarkebjarke.tally.domain.list.ListSortStore
import dk.bjarkebjarke.tally.domain.list.ListTypeFilter
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

/** The Lists screen's order and type choices in memory (M2-96, M2-198.1). */
class FakeListSortStore(
    initial: ListSort = ListSort.LAST_OPENED,
    var writeFails: Boolean = false,
) : ListSortStore {
    private val flow = MutableStateFlow(initial)
    var sort: ListSort by flow::value
    private val types = MutableStateFlow(ListTypeFilter.ALL)
    var type: ListTypeFilter by types::value

    override fun choice(): Flow<ListSort> = flow

    override suspend fun save(sort: ListSort): Boolean {
        if (!writeFails) this.sort = sort
        return !writeFails
    }

    override fun shownType(): Flow<ListTypeFilter> = types

    override suspend fun saveShownType(filter: ListTypeFilter): Boolean {
        if (!writeFails) type = filter
        return !writeFails
    }
}
