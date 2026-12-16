package dk.bjarkebjarke.tally.domain.list

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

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

    val seen: Boolean get() = synchronized(latest) { latest.values.any { it } }

    fun report(
        listener: String,
        pending: Boolean,
    ) {
        synchronized(latest) {
            latest[listener] = pending
            publish()
        }
    }

    /**
     * A detached listener keeps a pending write it saw: no later snapshot can report it sent, and the write stays in
     * Firestore's queue (L19). One whose last snapshot had none no longer counts; [clear] forgets all.
     */
    fun detach(listener: String): Boolean {
        synchronized(latest) {
            if (latest[listener] == false) latest.remove(listener)
            publish()
            return false // stub
        }
    }

    /** Stub: the failing-test step. */
    fun settle() = Unit

    fun clear() {
        synchronized(latest) {
            latest.clear()
            publish()
        }
    }

    private fun publish() {
        state.value = latest.values.any { it }
    }
}
