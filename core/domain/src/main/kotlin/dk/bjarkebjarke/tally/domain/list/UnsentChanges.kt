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

    /** Stub: the failing-test step. */
    fun detachedNames(): Set<String> = emptySet()

    /** Stub: the failing-test step. */
    fun settle(names: Set<String>) {
        if (names.isEmpty()) return
        synchronized(latest) {
            detached.forEach { latest.remove(it) }
            detached.clear()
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

/** Stub: the failing-test step. */
fun UnsentChanges.detachUntilSent(
    listener: String,
    scope: CoroutineScope,
    sent: suspend () -> Boolean,
) {
    detach(listener)
    scope.launch { sent() }
}
