package dk.bjarkebjarke.tally.data.list

import com.google.firebase.firestore.EventListener
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.ListenerRegistration
import dk.bjarkebjarke.tally.data.session.awaitRoom
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The names of the open list's listeners: the list doc [listId], its items and its order; alike but the last part. */
internal fun listKey(listId: String) = "open.$listId.list"

internal fun itemsKey(listId: String) = "open.$listId.items"

internal fun orderKey(listId: String) = "open.$listId.order"

/**
 * The server listeners on the open list's queries, and which it has not answered (M2-176.1), one per instance. The
 * Firestore client (27.2.0) does not count the denial of a listen removed before it came as its answer, takes the
 * server's snapshot for that answer when the query is listened to again, and drops it, so the list stays empty (#1264).
 * So a listener [register]ed here, once removed, stays with the client until the server has answered, telling nothing.
 *
 * After [limitMs] it goes unanswered: a phone that stays offline must not read every list it closed when it is back. A
 * connection lost meanwhile makes the client forget its listens, so that only matters within one round trip.
 *
 * With no [room] on the phone a listener stays, answered or not, until there is some (M2-372.3): Firestore writes when
 * it stops one, which would end the app.
 *
 * Not covered: a list the server had answered, closed by the user while its denials are on their way. Nothing tells.
 */
internal class UnansweredListens(
    private val scope: CoroutineScope,
    private val limitMs: Long = LIMIT_MS,
    private val room: () -> Boolean = { true },
) {
    /** Those the client still has; it drops a denied one. */
    private val listens = mutableSetOf<Listen<*>>()

    /** Whether a listen on [query] still waits, whose denial a listener registered now gets too. */
    fun on(query: String): Boolean = synchronized(listens) { listens.any { it.query == query && !it.answered } }

    /**
     * Whether a listener on [query] has to wait for [room], as Firestore writes when it starts one. Beside one that the
     * client still has, also one that was left, it writes nothing.
     */
    fun mustWait(query: String): Boolean = !room() && synchronized(listens) { listens.none { it.query == query } }

    /**
     * The household [listId] is read through is lost (M2-225), so the denials of the open list's listeners may be on
     * their way: what the server told them so far is no answer. One that is never denied stays for [limitMs].
     */
    fun suspect(listId: String) = suspectAll(listKey(listId).substringBeforeLast('.'))

    private fun suspectAll(list: String) =
        synchronized(listens) { listens.filter { it.list == list }.forEach { it.suspect() } }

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
        val list = query.substringBeforeLast('.')

        @Volatile private var limit: Job? = null
        private var left = false

        /**
         * Another listener of the list was denied, or its household lost, so a denial of this one may be on its way: no
         * snapshot answers it.
         */
        private var suspect = false

        /** By the latest snapshot: offline, the client goes back to the cache. A shorter drop does not show here. */
        var answered = false

        override fun onEvent(
            value: S?,
            error: FirebaseFirestoreException?,
        ) {
            val (told, ended) =
                synchronized(listens) {
                    answered = value == null || (!fromCache(value) && !suspect)
                    if (value == null) {
                        listens -= this
                        suspectAll(list) // R1-01 of #1347
                    }
                    !left to answered
                }
            if (told) {
                listener.onEvent(value, error)
            } else if (ended && (value == null || room())) {
                end() // with no room, [endLater] does
            }
        }

        fun suspect() {
            suspect = true
            answered = false
        }

        override fun remove() {
            synchronized(listens) {
                val now = answered && room()
                if (!left && !now) limit = scope.launch { endLater() }
                left = true
                if (!now) return
            }
            end()
        }

        private suspend fun endLater() {
            awaitRoom(room)
            if (!synchronized(listens) { answered }) {
                delay(limitMs)
                awaitRoom(room)
            }
            end()
        }

        private fun end() {
            registration?.remove()
            synchronized(listens) { listens -= this }
            limit?.cancel()
        }
    }

    private companion object {
        /** Well above a slow round trip: the client gives a connection it starts 10 s to answer. */
        const val LIMIT_MS = 60_000L
    }
}
