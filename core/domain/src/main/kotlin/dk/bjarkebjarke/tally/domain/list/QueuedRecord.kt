package dk.bjarkebjarke.tally.domain.list

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

/** The latest unanswered write of the item [itemId] of [listId], or of the list itself when null (M2-213). */
data class QueuedChange(
    val id: String,
    val listId: String,
    val itemId: String?,
    val wanted: Wanted,
)

/**
 * The [QueuedChange]s, app-private and never sent anywhere: ids and what is wanted, no list or item names. An
 * implementation throws nothing but `CancellationException`.
 */
interface QueuedChangeStore {
    suspend fun all(): List<QueuedChange>

    /** Stores [change] of what is stored; false when it could not be written. */
    suspend fun update(change: (List<QueuedChange>) -> List<QueuedChange>): Boolean
}

/**
 * What this phone queued and the server has not answered (M2-213), kept in [store] over a restart: one entry per item
 * or list, its latest change. A change is noted when it is queued and forgotten once it landed, or once what follows
 * its denial while the process lives (SYNC-02) is done. Accepted: once a change of the item landed, a resend included,
 * another one whose denial is still followed, or got no answer, goes untold; so does a loss whose message was sent but
 * never shown. [run] names this process; what another one noted is [left].
 * The steps run one after the other in [scope], in the order they were asked for, and nobody waits for the disk.
 */
class QueuedRecord(
    private val store: QueuedChangeStore,
    scope: CoroutineScope,
    private val run: String = UUID.randomUUID().toString(),
) {
    private val steps = Channel<suspend () -> Unit>(Channel.UNLIMITED)
    private val count = AtomicLong()

    init {
        scope.launch { for (step in steps) step() }
    }

    /** Notes [wanted] of [itemId], or of the list itself, in place of its earlier change; the id for [answered]. */
    fun queued(
        listId: String,
        itemId: String?,
        wanted: Wanted,
    ): String {
        val id = "$run/${count.incrementAndGet()}"
        change { all ->
            val (before, others) = all.partition { it.listId == listId && it.itemId == itemId }
            others + QueuedChange(id, listId, itemId, wanted.after(before.firstOrNull()?.wanted))
        }
        return id
    }

    /** The change [id] landed, was followed or was checked: forgotten, unless a later one took its place. */
    fun answered(id: String) = change { all -> all.filterNot { it.id == id } }

    /** What was queued on [listId], or on its [itemId] alone, is no longer wanted, or the user was told of its loss. */
    fun dropped(
        listId: String,
        itemId: String? = null,
    ) = change { all -> all.filterNot { it.listId == listId && (itemId == null || it.itemId == itemId) } }

    /** What earlier processes left unanswered. */
    suspend fun left(): List<QueuedChange> = inOrder { store.all().filterNot { it.id.startsWith("$run/") } }

    /** Forgets everything, at a sign-out; false when it could not be written. */
    suspend fun clear(): Boolean = inOrder { store.update { emptyList() } }

    private fun change(change: (List<QueuedChange>) -> List<QueuedChange>) {
        steps.trySend { store.update(change) }
    }

    private suspend fun <T> inOrder(step: suspend () -> T): T {
        val done = CompletableDeferred<T>()
        steps.trySend { done.complete(step()) }
        return done.await()
    }
}
