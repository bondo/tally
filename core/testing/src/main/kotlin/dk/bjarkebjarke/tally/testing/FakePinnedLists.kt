package dk.bjarkebjarke.tally.testing

import dk.bjarkebjarke.tally.domain.list.PinnedLists
import dk.bjarkebjarke.tally.domain.list.Pinning
import dk.bjarkebjarke.tally.domain.list.canPin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

/** My pinned lists (M2-197.1.2) in memory, with the limit of the real one. */
class FakePinnedLists(
    initial: Set<String> = emptySet(),
) : PinnedLists {
    private val flow = MutableStateFlow(initial)
    var ids: Set<String> by flow::value

    override fun pinned(): Flow<Set<String>> = flow

    override suspend fun pin(listId: String): Pinning =
        if (canPin(ids, listId)) {
            Pinning.Sent.also { ids = ids + listId }
        } else {
            Pinning.Full
        }

    override suspend fun unpin(listId: String): Pinning {
        ids = ids - listId
        return Pinning.Sent
    }
}
