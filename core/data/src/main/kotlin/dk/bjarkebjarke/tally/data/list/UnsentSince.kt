package dk.bjarkebjarke.tally.data.list

import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.EventListener
import com.google.firebase.firestore.FieldPath
import com.google.firebase.firestore.ListenSource
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.SnapshotListenOptions
import dk.bjarkebjarke.tally.domain.list.ListDenial
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Whether the doc of [listId] had an unsent write since a listener's [mark] (M2-176). Each listener marks on its own,
 * so one that listens again does not take away the reason of the other, whose denial comes later (#1264).
 */
internal class UnsentSince(
    val listId: String,
) {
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
 * M2-128.4.2: emits [shown] until the denied create of [listId] ([creates]) is answered for good; whether the list may
 * be on the server then. False at once when no create of it waits for that.
 */
internal suspend fun <S> FlowCollector<S>.emitTillCreated(
    listId: String,
    creates: StateFlow<Map<String, ListDenial>>,
    shown: Flow<S>,
): Boolean =
    creates.value[listId] == ListDenial.Held &&
        emitUntil(shown) { creates.first { it[listId] != ListDenial.Held }[listId] == null }

/**
 * [listener] on [doc] from [source]. The phone's copy is a query of its own, which no server read shares, as a Share's
 * would (R1-01, R2-01 of #1324): the client (27.2.0) passes that read's denial to the copy too or, once such a read
 * ended without one, to nobody, and crashes. A doc not in the copy tells nothing: the server answers after the writes.
 */
internal fun listenTo(
    doc: DocumentReference,
    source: ListenSource,
    listener: EventListener<DocumentSnapshot>,
): ListenerRegistration =
    if (source == ListenSource.CACHE) {
        val copy = doc.parent.whereEqualTo(FieldPath.documentId(), doc.id)
        copy.addSnapshotListener(listenOptions(source)) { snap, error ->
            if (snap?.isEmpty != true) listener.onEvent(snap?.single(), error)
        }
    } else {
        doc.addSnapshotListener(listenOptions(source), listener)
    }

/** Listener options with metadata changes, from [source]. */
internal fun listenOptions(source: ListenSource): SnapshotListenOptions =
    SnapshotListenOptions
        .Builder()
        .setMetadataChanges(MetadataChanges.INCLUDE)
        .setSource(source)
        .build()
