package dk.bjarkebjarke.tally.domain.list

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** Whether a change of this phone is still unsent, as it changes (SYNC-01 banner); the current state first. */
fun interface UnsentUpdates {
    fun updates(): Flow<Boolean>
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
    private val detached = HashSet<String>() // kept pending entries of listeners that are gone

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
     * A detached listener keeps a pending write it saw: no later snapshot can report it sent, and the write stays in
     * Firestore's queue (L19). One whose last snapshot had none no longer counts; [clear] forgets all. True when a
     * pending write is kept: the caller then waits for Firestore to send it and calls [settle] (M2-35.1, R1-01).
     */
    fun detach(listener: String): Boolean {
        synchronized(latest) {
            val kept = latest[listener] == true
            if (kept) detached.add(listener) else latest.remove(listener)
            publish()
            return kept
        }
    }

    /** The listeners that left with a pending write kept: what a wait started now covers (R2-07). */
    fun detachedNames(): Set<String> = synchronized(latest) { detached.toSet() }

    /**
     * Firestore sent the writes queued when [names] had left: what they kept is sent, so it no longer counts, for the
     * banner or for the sign-out question. A listener that attached again, or left later, is not dropped.
     */
    fun settle(names: Set<String>) {
        synchronized(latest) {
            names.filter { it in detached }.forEach {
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
