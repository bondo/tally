package dk.bjarkebjarke.tally.domain.list

/**
 * Whether an active listener's latest snapshot had a write not yet sent (M2.md L19): each listener reports its
 * snapshot's `hasPendingWrites` under its own name, and a detached one no longer counts. It only picks the sign-out
 * question's wording (wireframe 39, not 45). Thread-safe: listeners report from Firestore's threads.
 */
class UnsentChanges {
    private val latest = HashMap<String, Boolean>()

    val seen: Boolean get() = synchronized(latest) { latest.values.any { it } }

    fun report(
        listener: String,
        pending: Boolean,
    ) {
        synchronized(latest) { latest[listener] = pending }
    }

    fun detach(listener: String) {
        synchronized(latest) { latest.remove(listener) }
    }

    fun clear() {
        synchronized(latest) { latest.clear() }
    }
}
