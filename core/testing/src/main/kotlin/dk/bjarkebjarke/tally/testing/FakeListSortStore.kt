package dk.bjarkebjarke.tally.testing

import dk.bjarkebjarke.tally.domain.list.ListSort
import dk.bjarkebjarke.tally.domain.list.ListSortStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

/** The Lists screen's order choice in memory (M2-96). */
class FakeListSortStore(
    initial: ListSort = ListSort.LAST_OPENED,
    var writeFails: Boolean = false,
) : ListSortStore {
    private val flow = MutableStateFlow(initial)
    var sort: ListSort by flow::value

    override fun choice(): Flow<ListSort> = flow

    override suspend fun save(sort: ListSort): Boolean {
        if (!writeFails) this.sort = sort
        return !writeFails
    }
}
