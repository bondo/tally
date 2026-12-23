package dk.bjarkebjarke.tally.data.list

import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.EventListener
import com.google.firebase.firestore.FieldPath
import com.google.firebase.firestore.ListenSource
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.QuerySnapshot
import com.google.firebase.firestore.SnapshotListenOptions
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.launch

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

/** Emits [shown] until [done] answers, then its answer. A value waits for the collector, so [shown] may conflate. */
internal suspend fun <S> FlowCollector<S>.emitUntil(
    shown: Flow<S>,
    done: suspend () -> Boolean,
): Boolean {
    var answer = false
    emitAll(
        channelFlow {
            val showing = launch { shown.collect { send(it) } }
            answer = done()
            showing.cancel()
        }.buffer(Channel.RENDEZVOUS),
    )
    return answer
}

/**
 * [listener] on [doc] from [source], with metadata changes. The phone's copy is a query of its own, never sent to the
 * server, so that no server read shares it, as a Share's would (R1-01, R2-01 of #1324). The Firestore client (27.2.0)
 * passes the denial of such a read to the cache-only listeners of its query too; when the read ends without a denial,
 * as with no connection, it loses the query they are on, so that a later read never answers and the client crashes.
 */
internal fun listenTo(
    doc: DocumentReference,
    source: ListenSource,
    listener: EventListener<DocumentSnapshot>,
): ListenerRegistration =
    if (source == ListenSource.CACHE) {
        doc.parent.whereEqualTo(FieldPath.documentId(), doc.id).addSnapshotListener(options(source)) { snap, error ->
            val found = snap?.documents?.singleOrNull()
            if (found != null || error != null) listener.onEvent(found, error)
        }
    } else {
        doc.addSnapshotListener(options(source), listener)
    }

/** As the other [listenTo], of all of [items]: the copy's limit, which nothing reaches, makes it a query of its own. */
internal fun listenTo(
    items: CollectionReference,
    source: ListenSource,
    listener: EventListener<QuerySnapshot>,
): ListenerRegistration {
    val query = if (source == ListenSource.CACHE) items.limit(Int.MAX_VALUE.toLong()) else items
    return query.addSnapshotListener(options(source), listener)
}

private fun options(source: ListenSource): SnapshotListenOptions =
    SnapshotListenOptions
        .Builder()
        .setMetadataChanges(MetadataChanges.INCLUDE)
        .setSource(source)
        .build()
