package dk.bjarkebjarke.tally.testing

import dk.bjarkebjarke.tally.domain.list.Held
import dk.bjarkebjarke.tally.domain.list.QueuedChange
import dk.bjarkebjarke.tally.domain.list.QueuedChangeStore
import dk.bjarkebjarke.tally.domain.list.ServerCopy

/** The queued changes in memory (M2-213): what a process leaves here, the next one finds. */
class FakeQueuedChangeStore(
    var writeFails: Boolean = false,
) : QueuedChangeStore {
    var changes: List<QueuedChange> = emptyList()

    override suspend fun all() = changes

    override suspend fun update(change: (List<QueuedChange>) -> List<QueuedChange>): Boolean {
        if (!writeFails) changes = change(changes)
        return !writeFails
    }
}

/** What the server holds: [lists] by id, one not there unreadable; [offline], neither call is answered. */
class FakeServerCopy(
    var offline: Boolean = false,
    val lists: MutableMap<String, Map<String?, Held>> = mutableMapOf(),
) : ServerCopy {
    var reads = 0

    /** Runs before each read is answered. */
    var onRead: suspend () -> Unit = {}

    override suspend fun sent() = !offline

    override suspend fun read(
        listId: String,
        itemIds: Set<String>,
    ): Map<String?, Held>? {
        reads++
        onRead()
        return if (offline) null else lists[listId].orEmpty().filterKeys { it == null || it in itemIds }
    }
}
