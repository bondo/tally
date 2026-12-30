package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.connectivity.WAITING_LIMIT_MS
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch

/** Whether a change of this phone is still unsent, as it changes (SYNC-01 banner); the current state first. */
fun interface UnsentUpdates {
    fun updates(): Flow<Boolean>

    /** Suspends till the changes queued at the call are sent, then true; false when that will not be known. */
    suspend fun awaitPendingWrites(): Boolean = awaitCancellation()

    /** Whether a change has been unsent for longer than [WAITING_LIMIT_MS], as it changes; false first. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun overdue(): Flow<Boolean> =
        updates()
            .transformLatest { pending ->
                if (pending) delay(WAITING_LIMIT_MS)
                emit(pending)
            }.onStart { emit(false) }
}

/**
 * Whether an active listener's latest snapshot had a write not yet sent (M2.md L19): each listener reports its
 * snapshot's `hasPendingWrites` under its own name, and a detached one keeps what it saw if that was pending. It only
 * picks the sign-out question's wording (wireframe 39, not 45). Thread-safe: listeners report from Firestore's threads.
 */
class UnsentChanges {
    private val state = MutableStateFlow(false)

    /** [seen] as a flow, for the offline banner (SYNC-01): it stays while a change waits to be sent. */
    val updates: StateFlow<Boolean> = state

    private val latest = HashMap<String, Boolean>()
    private val detached = HashMap<String, Long>() // kept pending entries of listeners that are gone, by detach number
    private var detaches = 0L

    val seen: Boolean get() = synchronized(latest) { latest.values.any { it } }

    fun report(
        listener: String,
        pending: Boolean,
    ) {
        synchronized(latest) {
            latest[listener] = pending
            detached.remove(listener) // it listens again, and its snapshots speak for it
            publish()
        }
    }

    /**
     * A detached listener keeps a pending write it saw: no later snapshot can report it sent (L19). One whose last
     * snapshot had none no longer counts; [clear] forgets all. True when a write is kept: then [settle] it when sent.
     */
    fun detach(listener: String): Boolean {
        synchronized(latest) {
            val kept = latest[listener] == true
            if (kept) detached[listener] = ++detaches else latest.remove(listener)
            publish()
            return kept
        }
    }

    /** The listeners that left with a pending write kept: what a wait started now covers (R2-07). */
    fun detachedNames(): Map<String, Long> = synchronized(latest) { detached.toMap() }

    /** Firestore sent what [names] kept (each detach, not each name): it no longer counts; a newer detach stays. */
    fun settle(names: Map<String, Long>) {
        synchronized(latest) {
            names.filter { (name, detach) -> detached[name] == detach }.keys.forEach {
                latest.remove(it)
                detached.remove(it)
            }
            publish()
        }
    }

    fun clear() {
        synchronized(latest) {
            latest.clear()
            detached.clear()
            publish()
        }
    }

    private fun publish() {
        state.value = latest.values.any { it }
    }
}

/**
 * [listener] is gone (M2-35.1, R1-01). A pending write it saw stays in Firestore's queue and counts as unsent (L19).
 * When [sent] says Firestore has sent every write queued now, it and the other kept writes no longer count, or the
 * offline bar would stay for ever. A failed wait (user changed, instance ended) keeps them: sign-out still asks.
 */
fun UnsentChanges.detachUntilSent(
    listener: String,
    scope: CoroutineScope,
    sent: suspend () -> Boolean,
) {
    if (!detach(listener)) return
    val covered = detachedNames()
    scope.launch { if (sent()) settle(covered) }
}
