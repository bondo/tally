package dk.bjarkebjarke.tally.testing

import dk.bjarkebjarke.tally.domain.list.ArchivedLists
import dk.bjarkebjarke.tally.domain.list.Archiving
import dk.bjarkebjarke.tally.domain.list.canArchive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

/** My archived lists (M2-199.1) in memory, with the real limit; archive and bring back take the pin off in [pins]. */
class FakeArchivedLists(
    initial: Set<String> = emptySet(),
    private val pins: FakePinnedLists? = null,
) : ArchivedLists {
    private val flow = MutableStateFlow(initial)
    var ids: Set<String> by flow::value

    override fun archived(): Flow<Set<String>> = flow

    override suspend fun archive(listId: String): Archiving =
        if (canArchive(ids, listId)) {
            pins?.unpin(listId)
            ids = ids + listId
            Archiving.Sent
        } else {
            Archiving.Full
        }

    override suspend fun unarchive(listId: String): Archiving {
        pins?.unpin(listId)
        ids = ids - listId
        return Archiving.Sent
    }
}
