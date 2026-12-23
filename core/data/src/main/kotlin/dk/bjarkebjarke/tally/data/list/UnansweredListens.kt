package dk.bjarkebjarke.tally.data.list

import com.google.firebase.firestore.EventListener
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.ListenerRegistration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The name of the open list's listener on the list doc [listId]. */
internal fun listKey(listId: String) = "open.$listId.list"

/**
 * The server listeners on the open list's queries that the server has not answered (M2-176.1), one per instance. The
 * Firestore client (27.2.0) does not count the denial of a listen removed before it came as its answer, takes the
 * server's snapshot for that answer when the query is listened to again, and drops it, so the list stays empty (#1264).
 * So a listener [register]ed here, once removed, stays with the client until the server has answered, telling nothing.
 *
 * After [limitMs] it goes unanswered: a phone that stays offline must not read every list it closed when it is back. A
 * connection lost meanwhile makes the client forget its listens, so that only matters within one round trip.
 */
internal class UnansweredListens(
    private val scope: CoroutineScope,
    private val limitMs: Long = LIMIT_MS,
) {
    /** Those the client still has; it drops a denied one. */
    private val listens = mutableSetOf<Listen<*>>()

    /** Whether a listen on [query] still waits, whose denial a listener registered now gets too. */
    fun on(query: String): Boolean = synchronized(listens) { listens.any { it.query == query && !it.answered } }

    /**
     * [listener] on [query] by [start], a registration on the server with metadata changes; [fromCache] says a snapshot
     * is not the server's. After the `remove()` of the registration this gives, [listener] is told nothing.
     */
    fun <S : Any> register(
        query: String,
        fromCache: (S) -> Boolean,
        listener: EventListener<S>,
        start: (EventListener<S>) -> ListenerRegistration,
    ): ListenerRegistration {
        val listen = Listen(query, fromCache, listener)
        synchronized(listens) { listens += listen }
        try {
            listen.registration = start(listen)
        } catch (terminated: IllegalStateException) {
            synchronized(listens) { listens -= listen }
            throw terminated
        }
        return listen
    }

    private inner class Listen<S : Any>(
        val query: String,
        private val fromCache: (S) -> Boolean,
        private val listener: EventListener<S>,
    ) : EventListener<S>,
        ListenerRegistration {
        @Volatile var registration: ListenerRegistration? = null
        private val list = query.substringBeforeLast('.')
        private var limit: Job? = null
        private var left = false

        /** By the latest snapshot: offline, the client goes back to the cache. A shorter drop does not show here. */
        var answered = false

        override fun onEvent(
            value: S?,
            error: FirebaseFirestoreException?,
        ) {
            val told =
                synchronized(listens) {
                    answered = value == null || !fromCache(value)
                    if (value == null) {
                        listens -= this
                        // the denial of the list's other listener, answered before, is on its way too (R1-01 of #1347)
                        listens.forEach { if (it.list == list) it.answered = false }
                    }
                    !left
                }
            if (told) {
                listener.onEvent(value, error)
            } else if (answered) {
                end()
            }
        }

        override fun remove() {
            synchronized(listens) {
                if (!left) limit = scope.launch { end(after = limitMs) }
                left = true
                if (!answered) return
            }
            end()
        }

        private suspend fun end(after: Long) {
            delay(after)
            end()
        }

        private fun end() {
            registration?.remove()
            synchronized(listens) { listens.remove(this).let { limit } }?.cancel()
        }
    }

    private companion object {
        /** Well above a slow round trip: the client gives a connection it starts 10 s to answer. */
        const val LIMIT_MS = 60_000L
    }
}
