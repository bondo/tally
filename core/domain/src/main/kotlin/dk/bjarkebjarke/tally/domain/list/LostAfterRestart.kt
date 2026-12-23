package dk.bjarkebjarke.tally.domain.list

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import java.time.Instant

/** An item, or the list itself (never had), as the server holds it. */
data class Held(
    val have: Boolean,
    val updatedAt: Instant,
)

/**
 * What the server holds once a change landed, without its name or years: the item or list is [there] or not, its [have]
 * when the change sets it, and an edit's or rename's new `updatedAt`, so any but [was], the one it had before.
 */
data class Wanted(
    val there: Boolean = true,
    val have: Boolean? = null,
    val was: Instant? = null,
) {
    /** This change queued after [before] of the same item: an edit leaves the have that one set. */
    fun after(before: Wanted?): Wanted = if (there && have == null) copy(have = before?.have) else this

    /** Whether [held], null when it is not there, shows that the change landed. */
    fun landed(held: Held?): Boolean =
        if (held == null || !there) (held != null) == there else have in setOf(null, held.have) && was != held.updatedAt

    companion object {
        /** What [change] wants of its item, last written at [was] as far as this phone knows. */
        fun by(
            change: ItemChange,
            was: Instant? = null,
        ): Wanted =
            when (change) {
                is ItemChange.Create -> Wanted()
                is ItemChange.Delete -> Wanted(there = false)
                is ItemChange.Edit -> Wanted(was = was)
                is ItemChange.SetHave -> Wanted(have = change.have)
            }
    }
}

/** The server's lists as [LostAfterRestart] reads them. Throws nothing but `CancellationException`. */
interface ServerCopy {
    /** Waits until the server has answered every queued write; false when that failed. */
    suspend fun sent(): Boolean

    /**
     * The list [listId] (under null) and those of its [itemIds] that are there, without this phone's unsent changes;
     * empty when the list is gone, being deleted or no longer readable, null when the server did not answer.
     */
    suspend fun read(
        listId: String,
        itemIds: Set<String>,
    ): Map<String?, Held>?
}

/**
 * D-03 (M2-213, owner decision 7929668571 item 3): Firestore sends what a process left queued at the next start, but
 * answers nobody, so a refused change would disappear without a word. This compares what [record] kept of those changes
 * with the server, right after the queue was sent, and tells of all that did not land in one general message.
 *
 * Accepted: a name or years refused by newer rules go untold when something else wrote the item since, and a change
 * that landed is told of as lost when another member undid it in the moment before the read.
 */
class LostAfterRestart(
    private val record: QueuedRecord,
    private val server: ServerCopy,
) {
    private val lost = Channel<Unit>(Channel.CONFLATED)

    /** A value when changes were lost; it waits for the one collector. */
    val found: Flow<Unit> = lost.receiveAsFlow()

    /** Checks once, waiting for the connection; what the server did not answer for stays for the next start. */
    suspend fun run() {
        if (record.left().isEmpty() || !server.sent()) return
        val lists =
            record.left().groupBy { it.listId }.mapValues { (listId, changes) ->
                server.read(listId, changes.mapNotNull { it.itemId }.toSet())
            }
        // Read again: what the user changed or deleted meanwhile is no longer left.
        val checked = record.left().mapNotNull { change -> lists[change.listId]?.let { change to it } }
        if (checked.any { (change, held) -> null !in held || !change.wanted.landed(held[change.itemId]) }) {
            lost.trySend(Unit)
        }
        checked.forEach { (change, _) -> record.answered(change.id) }
    }
}
