package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.connectivity.ConnectivityUpdates
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

private const val TRIES = 5
private const val RETRY_MS = 10_000L

/** An item, or the list itself (never had), as the server holds it. */
data class Held(
    val have: Boolean,
    val updatedAt: Instant,
)

/**
 * What the server holds once a change landed, without its name or years: the item or list is [there] or not, its [have]
 * when the change sets it, and an edit's or rename's new `updatedAt`, so any but [was], the server's before it (null:
 * not known, as the item had an unsent change).
 */
data class Wanted(
    val there: Boolean = true,
    val have: Boolean? = null,
    val was: Instant? = null,
) {
    /** This change queued after [before], unanswered, of the same item: it leaves the have and edit of that one. */
    fun after(before: Wanted?): Wanted =
        if (there) copy(have = have ?: before?.have, was = was ?: before?.was) else this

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
 * with the server, right after the queue was sent, and tells of all that did not land in one general message; also of
 * what was refused while that process lived, but whose own message was never shown, which is not compared (M2-213.4).
 *
 * Accepted: what newer rules refuse goes untold when a later change of the item was answered; a name or years also when
 * anything else, a tick of the same Save too, wrote the item since or was unsent before; a rename after any other write
 * of its list. The server is compared as it is when the check runs: a change that landed and that another member undid
 * before that is told of as lost, as is one that was answered when a later change of its item was not.
 */
class LostAfterRestart(
    private val record: QueuedRecord,
    private val server: ServerCopy,
    private val network: ConnectivityUpdates,
) {
    private val lost = Channel<Unit>(Channel.CONFLATED)

    /** The ids of the changes found lost; [found] speaks of those still in [record], kept there until it was shown. */
    private val untold: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** A value when changes were lost; it waits for the one collector, who calls [told] once it was shown. */
    val found: Flow<Unit> = lost.receiveAsFlow()

    /**
     * Checks once, each try waiting for the network (M2-213.4): [ServerCopy.sent] does not, with nothing left to send,
     * and then a loss known already is told of without one.
     * What the server did not answer for in all tries stays for the next start. Accepted: on a network that Android
     * does not validate no try is made, and what one try found waits with the rest when the network goes.
     */
    suspend fun run() {
        val left = record.left()
        untold += left.filter { it.refused }.map { it.id }
        if (left.isEmpty() || !server.sent()) return
        var tries = 1
        while (!answered() && tries++ < TRIES) delay(RETRY_MS)
        if (record.left().any { it.id in untold }) lost.trySend(Unit) // once, for what is still left after all tries
    }

    /** The message was shown to its end: its changes are forgotten. */
    fun told() =
        untold.toList().forEach {
            record.answered(it)
            untold -= it
        }

    /** One try, if anything is left to compare; as [compared]. */
    private suspend fun answered(): Boolean {
        if (left().isEmpty()) return true
        network.updates().first { online -> online }
        return compared()
    }

    /** Compares what is left with the server; false when it did not answer for every list. */
    private suspend fun compared(): Boolean {
        val lists =
            left().groupBy { it.listId }.mapValues { (listId, changes) ->
                server.read(listId, changes.mapNotNull { it.itemId }.toSet())
            }
        // Read again: what the user changed or deleted meanwhile is no longer left.
        val checked = left().mapNotNull { change -> lists[change.listId]?.let { change to it } }
        val (landed, refused) =
            checked.partition { (change, held) -> null in held && change.wanted.landed(held[change.itemId]) }
        landed.forEach { (change, _) -> record.answered(change.id) }
        untold += refused.map { (change, _) -> change.id }
        return null !in lists.values
    }

    private suspend fun left() = record.left().filterNot { it.id in untold }
}
