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
 * The server listeners on the open list's queries that the server has not answered (M2-176.1), one per session. The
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
    private val waiting = mutableSetOf<Listen<*>>()

    /** Whether a listen on [query] still waits, whose denial a listener registered now gets too. */
    fun on(query: String): Boolean = synchronized(waiting) { waiting.any { it.query == query } }

    /** Forgets them all: the instance is terminated, so no answer comes. */
    fun clear() = synchronized(waiting) { waiting.clear() }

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
        listen.waits(true)
        try {
            listen.registration = start(listen)
        } catch (terminated: IllegalStateException) {
            listen.waits(false)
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
        private var answered = false // by the latest snapshot: one from the cache follows a lost connection
        private var limit: Job? = null
        private var left = false

        fun waits(now: Boolean) = synchronized(waiting) { if (now) waiting += this else waiting -= this }

        override fun onEvent(
            value: S?,
            error: FirebaseFirestoreException?,
        ) {
            val told =
                synchronized(this) {
                    answered = value == null || !fromCache(value)
                    !left
                }
            when {
                told -> waits(!answered).also { listener.onEvent(value, error) }
                answered -> end()
            }
        }

        override fun remove() {
            val now =
                synchronized(this) {
                    if (left) return
                    left = true
                    if (!answered) {
                        limit =
                            scope.launch {
                                delay(limitMs)
                                end()
                            }
                    }
                    answered
                }
            if (now) end()
        }

        private fun end() {
            waits(false)
            registration?.remove()
            synchronized(this) { limit }?.cancel()
        }
    }

    private companion object {
        /** Well above a slow round trip: the client itself counts as offline after 10 s without an answer. */
        const val LIMIT_MS = 60_000L
    }
}
