package dk.bjarkebjarke.tally.domain.list

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

/**
 * The latest unanswered write of the item [itemId] of [listId], or of the list itself when null (M2-213), or a
 * [refused] one whose message was not shown yet (M2-213.4).
 */
data class QueuedChange(
    val id: String,
    val listId: String,
    val itemId: String?,
    val wanted: Wanted,
    val refused: Boolean = false,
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
 * its denial while the process lives (SYNC-02) is done; one the user is told of only once that message was shown
 * ([refused], M2-213.4), so the next start tells of one never shown. Accepted: once a change of the item landed, a
 * resend included, an earlier one it took the place of goes untold when its denial is still followed, got no answer or
 * its message was never shown. [run] names this process; what another one noted is [left].
 * The steps run one after the other, in the order they were asked for. The changes run in [scope], so nobody waits for
 * the disk; [left] and [clear] run in their caller, so they still work once [scope] ended.
 */
class QueuedRecord(
    private val store: QueuedChangeStore,
    private val scope: CoroutineScope,
    private val run: String = UUID.randomUUID().toString(),
) {
    private val order = Mutex() // fair: who asks first is first
    private val count = AtomicLong()
    internal val nextId get() = "$run/${count.incrementAndGet()}"

    /**
     * Notes [wanted] of [itemId], or of the list itself, in place of its earlier change; the id for [answered]. An
     * earlier one that was [refused] stays beside it, and leaves it nothing: that loss has a message of its own.
     */
    fun queued(
        listId: String,
        itemId: String?,
        wanted: Wanted,
    ): String {
        val id = nextId
        change { all ->
            val (before, others) = all.partition { it.listId == listId && it.itemId == itemId && !it.refused }
            others + QueuedChange(id, listId, itemId, wanted.after(before.firstOrNull()?.wanted))
        }
        return id
    }

    /** The change [id] landed, was followed or was checked: forgotten, unless a later one took its place. */
    fun answered(id: String) = change { all -> all.filterNot { it.id == id } }

    /** What follows the answer of the change [id] is done: forgotten, unless [refused] marked it for a message. */
    fun settled(id: String) = change { all -> all.filterNot { it.id == id && !it.refused } }

    /**
     * The user is to be told that the changes [ids] are lost: marked, so that the next start tells of them whatever was
     * written since, until the answer runs, once that was shown.
     */
    fun refused(ids: Set<String>): () -> Unit = refused { it.id in ids }

    /** As the other, for all queued until now on [listId], or on its [itemId] alone: a lost new list or add. */
    fun refused(
        listId: String,
        itemId: String?,
    ): () -> Unit = refused { it.listId == listId && (itemId == null || it.itemId == itemId) }

    private fun refused(lost: (QueuedChange) -> Boolean): () -> Unit {
        val ids = mutableSetOf<String>() // those lost now, not what is queued before the message is over
        change { all ->
            ids += all.filter(lost).map { it.id }
            all.map { if (it.id in ids) it.copy(refused = true) else it }
        }
        return { change { all -> all.filterNot { it.id in ids } } }
    }

    /** What was queued on [listId] is no longer wanted. */
    fun dropped(listId: String) = change { all -> all.filterNot { it.listId == listId } }

    /** What earlier processes left unanswered. */
    suspend fun left(): List<QueuedChange> = order.withLock { store.all().filterNot { it.id.startsWith("$run/") } }

    /** Whether a change has no answer, of any process; one the server refused has (M2-374). */
    suspend fun unanswered(): Boolean = order.withLock { store.all().any { !it.refused } }

    /** Forgets everything, at a sign-out; false when it could not be written. */
    suspend fun clear(): Boolean = order.withLock { store.update { emptyList() } }

    /** Undispatched: it has its place in the [order] when this returns. */
    internal fun change(change: (List<QueuedChange>) -> List<QueuedChange>) {
        scope.launch(start = CoroutineStart.UNDISPATCHED) { order.withLock { store.update(change) } }
    }
}

/**
 * A change that wants [wanted] of [itemId] is not sent, as the phone's copy has it so: a have that the item's entry
 * wants is that one now, also for a later change. The entry keeps its id, so it is forgotten with its own change.
 */
fun QueuedRecord.unsent(
    listId: String,
    itemId: String,
    wanted: Wanted,
) = change { all ->
    all.map {
        val takenBack = it.listId == listId && it.itemId == itemId && !it.refused && it.wanted.have != null
        if (takenBack) it.copy(wanted = it.wanted.copy(have = wanted.have)) else it
    }
}

/**
 * The change [id] is about to be [QueuedRecord.refused], but the tick or untick whose place it took is not: a have that
 * its entry wants is noted beside it, as a change of its own; the id of that.
 */
fun QueuedRecord.haveApart(id: String): String {
    val apart = nextId
    change { all ->
        val ticked = all.filter { it.id == id && it.wanted.have != null }
        all + ticked.map { it.copy(id = apart, wanted = Wanted(have = it.wanted.have)) }
    }
    return apart
}
