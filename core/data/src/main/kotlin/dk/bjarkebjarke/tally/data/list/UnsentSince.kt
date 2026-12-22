package dk.bjarkebjarke.tally.data.list

import com.google.firebase.firestore.ListenSource
import com.google.firebase.firestore.MetadataChanges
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

/** Listener options with metadata changes, from [source]. */
internal fun listenOptions(source: ListenSource): SnapshotListenOptions =
    SnapshotListenOptions
        .Builder()
        .setMetadataChanges(MetadataChanges.INCLUDE)
        .setSource(source)
        .build()
