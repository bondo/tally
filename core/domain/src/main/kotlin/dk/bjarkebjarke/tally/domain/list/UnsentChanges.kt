package dk.bjarkebjarke.tally.domain.list

/**
 * Whether an active listener's latest snapshot had a write not yet sent (M2.md L19): each listener reports its
 * snapshot's `hasPendingWrites` under its own name, and a detached one keeps what it saw if that was pending. It only
 * picks the sign-out question's wording (wireframe 39, not 45). Thread-safe: listeners report from Firestore's threads.
 */
class UnsentChanges {
    /** Stub: the failing-test step. */
    val updates: kotlinx.coroutines.flow.StateFlow<Boolean> = kotlinx.coroutines.flow.MutableStateFlow(false)

    private val latest = HashMap<String, Boolean>()

    val seen: Boolean get() = synchronized(latest) { latest.values.any { it } }

    fun report(
        listener: String,
        pending: Boolean,
    ) {
        synchronized(latest) { latest[listener] = pending }
    }

    /**
     * A detached listener keeps a pending write it saw: no later snapshot can report it sent, and the write stays in
     * Firestore's queue (L19). One whose last snapshot had none no longer counts; [clear] forgets all.
     */
    fun detach(listener: String) {
        synchronized(latest) { if (latest[listener] == false) latest.remove(listener) }
    }

    fun clear() {
        synchronized(latest) { latest.clear() }
    }
}
