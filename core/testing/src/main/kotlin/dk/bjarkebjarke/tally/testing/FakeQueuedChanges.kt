package dk.bjarkebjarke.tally.testing

import dk.bjarkebjarke.tally.domain.list.Held
import dk.bjarkebjarke.tally.domain.list.QueuedChange
import dk.bjarkebjarke.tally.domain.list.QueuedChangeStore
import dk.bjarkebjarke.tally.domain.list.ServerCopy

/** The queued changes in memory (M2-213): what a process leaves here, the next one finds. */
class FakeQueuedChangeStore : QueuedChangeStore {
    var writeFails = false
    var changes: List<QueuedChange> = emptyList()

    override suspend fun all() = changes

    override suspend fun update(change: (List<QueuedChange>) -> List<QueuedChange>): Boolean {
        if (!writeFails) changes = change(changes)
        return !writeFails
    }
}

/** The server: [lists] by id, one not there unreadable; [unanswered] reads, by number; [sent]: the queue is. */
class FakeServerCopy : ServerCopy {
    val unanswered = mutableSetOf<Int>()
    var sent = true
    val lists = mutableMapOf<String, Map<String?, Held>>()
    var reads = 0
    var onRead: suspend () -> Unit = {} // runs before each read is answered

    override suspend fun sent() = sent

    override suspend fun read(
        listId: String,
        itemIds: Set<String>,
    ): Map<String?, Held>? {
        reads++
        onRead()
        return if (reads in unanswered) null else lists[listId].orEmpty().filterKeys { it == null || it in itemIds }
    }
}
