package dk.bjarkebjarke.tally.data.list

import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.EventListener
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code
import com.google.firebase.firestore.ListenSource
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.QuerySnapshot
import com.google.firebase.firestore.SnapshotListenOptions
import com.google.firebase.firestore.SnapshotMetadata
import dk.bjarkebjarke.tally.data.household.started
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

/**
 * The two listeners of the open list [listId] ([FirestoreItems.open]): [list], its doc, and [items]. A denied listen is
 * unreadable (SYNC-02) unless the list doc had a write of this phone's unsent since that listen began: a create can
 * land after the listens, and after only one of them was denied (R1-01, S3-01). The denied one then shows the phone's
 * own copy until the queued writes are sent (#790 R2-04) and listens again.
 *
 * Each does so after its own denial and leaves the other registered (M2-176, #1264). The Firestore client (27.2.0)
 * does not count the denial of a listen that was removed before the denial came as its answer. When the same query is
 * listened to again, it takes the server's snapshot for that missing answer and drops it, so the list stays empty. A
 * collector that leaves still removes both at once (M2-176.1).
 */
internal class OpenListListeners(
    private val session: FirestoreSession,
    private val listId: String,
) {
    private val unsent = UnsentSince()

    val list: Flow<DocumentSnapshot> =
        followed("open.$listId.list", DocumentSnapshot::getMetadata, unsent::seen) { options, listener ->
            session.list(listId).addSnapshotListener(options, listener)
        }

    val items: Flow<QuerySnapshot> =
        followed("open.$listId.items", QuerySnapshot::getMetadata, {}) { options, listener ->
            session.items(listId).addSnapshotListener(options, listener)
        }

    /** [register]'s listener, again after a denial while [unsent]; [report] gets each `hasPendingWrites`. */
    private fun <S : Any> followed(
        key: String,
        metadata: (S) -> SnapshotMetadata,
        report: (Boolean) -> Unit,
        register: (SnapshotListenOptions, EventListener<S>) -> ListenerRegistration,
    ): Flow<S> =
        flow {
            var mark = 0
            val server =
                listen(key, metadata, report) {
                    report(false) // a new listener of the list doc tells by its first snapshot, at once
                    mark = unsent.mark()
                    register(SERVER, it)
                }
            val copy = listen(key, metadata, report) { register(COPY, it) }
            emitAll(
                server.retryWhen { cause, _ ->
                    cause is FirebaseFirestoreException && unsent.since(mark) && emitUntilSent(copy)
                },
            )
        }

    /**
     * Emits [copy] until every queued write was sent, then true; false when a user change failed the wait or the
     * instance was terminated. A snapshot waits for the collector, as the listeners' own do.
     */
    private suspend fun <S> FlowCollector<S>.emitUntilSent(copy: Flow<S>): Boolean {
        var sent = false
        emitAll(
            channelFlow {
                val shown = launch { copy.collect { send(it) } }
                sent = sent()
                shown.cancel()
            }.buffer(Channel.RENDEZVOUS),
        )
        return sent
    }

    private suspend fun sent(): Boolean =
        try {
            started { session.firestore().waitForPendingWrites() }.await()
            true
        } catch (expected: FirebaseFirestoreException) {
            false
        }

    /**
     * [register]'s listener as a conflated flow of its latest snapshot, reporting `hasPendingWrites` under [key] (L19)
     * and to [report]. An error, or a registration on the instance a sign-out terminated, ends it with a
     * [FirebaseFirestoreException].
     */
    private fun <S : Any> listen(
        key: String,
        metadata: (S) -> SnapshotMetadata,
        report: (Boolean) -> Unit,
        register: (EventListener<S>) -> ListenerRegistration,
    ): Flow<S> =
        callbackFlow {
            val gate = ListenerGate()
            val listener =
                EventListener<S> { snap, error ->
                    if (error != null) {
                        close(error)
                    } else if (snap != null) {
                        gate.report {
                            val unsent = metadata(snap).hasPendingWrites()
                            report(unsent)
                            session.unsent.report(key, unsent)
                        }
                        trySend(snap)
                    }
                }
            val registration =
                try {
                    register(listener)
                } catch (expected: IllegalStateException) {
                    null
                }
            if (registration == null) close(FirebaseFirestoreException("terminated", Code.ABORTED))
            awaitClose {
                registration?.remove()
                gate.close { session.detachUnsent(key) }
            }
        }.conflate()

    private companion object {
        val SERVER: SnapshotListenOptions = options(ListenSource.DEFAULT)
        val COPY: SnapshotListenOptions = options(ListenSource.CACHE)

        fun options(source: ListenSource) =
            SnapshotListenOptions
                .Builder()
                .setMetadataChanges(MetadataChanges.INCLUDE)
                .setSource(source)
                .build()
    }
}

/**
 * Whether the list doc had an unsent write since a listener's [mark] (M2-176). Each listener marks on its own, so one
 * that listens again does not take away the reason of the other, whose denial comes later (#1264).
 */
internal class UnsentSince {
    private var unsent = false
    private var count = 0

    /** A snapshot of the list doc: [now] is its `hasPendingWrites`. */
    @Synchronized
    fun seen(now: Boolean) {
        unsent = now
        if (now) count++
    }

    /** Now, for [since]; a write that is unsent now counts as seen after it. */
    @Synchronized
    fun mark(): Int = if (unsent) count - 1 else count

    @Synchronized
    fun since(mark: Int): Boolean = count > mark
}
