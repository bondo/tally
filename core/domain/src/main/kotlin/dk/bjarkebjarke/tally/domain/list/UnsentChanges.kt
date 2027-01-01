package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.connectivity.WAITING_CHECK_MS
import dk.bjarkebjarke.tally.domain.connectivity.WAITING_LIMIT_MS
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Whether a change of this phone is still unsent, as it changes (SYNC-01 banner); the current state first. */
fun interface UnsentUpdates {
    fun updates(): Flow<Boolean>

    /** Emits each time a change may have been queued, also while [updates] already says so, and once at the start. */
    val changes: Flow<Any> get() = updates()

    /** Suspends till the changes queued at the call are sent, then true; false when that will not be known. */
    suspend fun awaitPendingWrites(): Boolean = awaitCancellation()

    /**
     * Whether a change has been unsent for [WAITING_LIMIT_MS], as it changes; false first (M2-411). The one flag of
     * [updates] does not say which change waits, so while it is up an [awaitPendingWrites] starts after each of
     * [changes], at most one every [WAITING_CHECK_MS]: it covers the changes queued when it starts, and one that runs
     * for the limit means that one of those is that old. It says so till the latest such wait has an answer.
     *
     * The library holds every wait till the server answers it, so none is started just because time passes. Only what
     * keeps [updates] up is dated: a change that [changes] does not tell of, when an earlier wait is answered. A pin or
     * an archive writes a document whose listener reports nothing, so it is never dated (M2-414).
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val overdue: Flow<Boolean>
        get() =
            updates()
                .distinctUntilChanged()
                .flatMapLatest { pending -> if (pending) lateWaits(changes, ::awaitPendingWrites) else flowOf(false) }
                .onStart { emit(false) }
                .distinctUntilChanged()
}

/**
 * Whether the latest wait that has run for [WAITING_LIMIT_MS] has no answer yet; it covers all that the older ones do.
 * A wait starts after each of [changes] and after each answer, as something may be left that no wait covers.
 */
@OptIn(ExperimentalCoroutinesApi::class)
private fun lateWaits(
    changes: Flow<Any>,
    sent: suspend () -> Boolean,
): Flow<Boolean> =
    channelFlow {
        val undated = Channel<Unit>(Channel.CONFLATED)
        launch { changes.collect { undated.send(Unit) } }
        val turnedLate = Channel<Deferred<Boolean>>(Channel.UNLIMITED)
        launch {
            undated.receiveAsFlow().collect {
                launch {
                    val answer = this@channelFlow.async { sent() }
                    if (withTimeoutOrNull(WAITING_LIMIT_MS) { answer.await() } == null) turnedLate.send(answer)
                    answer.await()
                    undated.send(Unit)
                }
                delay(WAITING_CHECK_MS)
            }
        }
        turnedLate.receiveAsFlow().collectLatest { answer ->
            send(true)
            answer.await() // sent, or never to be known: either way it no longer says anything
            send(false)
        }
    }

/**
 * Whether an active listener's latest snapshot had a write not yet sent (M2.md L19): each listener reports its
 * snapshot's `hasPendingWrites` under its own name, and a detached one keeps what it saw if that was pending. It only
 * picks the sign-out question's wording (wireframe 39, not 45). Thread-safe: listeners report from Firestore's threads.
 */
class UnsentChanges {
    private val state = MutableStateFlow(false)
    private val pendingReports = MutableStateFlow(0L)

    /**
     * Rises with each report of a snapshot with a write not yet sent: each new change that a listener's snapshot shows
     * brings one, also while [updates] is already true ([UnsentUpdates.changes]).
     */
    val changes: StateFlow<Long> = pendingReports

    /** [seen] as a flow, from which the offline banner dates the changes that wait (SYNC-01). */
    val updates: StateFlow<Boolean> = state

    private val latest = HashMap<String, Boolean>()
    private val detached = HashMap<String, Long>() // kept pending entries of listeners that are gone, by detach number
    private var detaches = 0L

    val seen: Boolean get() = synchronized(latest) { latest.values.any { it } }

    fun report(
        listener: String,
        pending: Boolean,
    ) {
        synchronized(latest) {
            latest[listener] = pending
            if (pending) pendingReports.value++
            detached.remove(listener) // it listens again, and its snapshots speak for it
            publish()
        }
    }

    /**
     * A detached listener keeps a pending write it saw: no later snapshot can report it sent (L19). One whose last
     * snapshot had none no longer counts; [clear] forgets all. True when a write is kept: then [settle] it when sent.
     */
    fun detach(listener: String): Boolean {
        synchronized(latest) {
            val kept = latest[listener] == true
            if (kept) detached[listener] = ++detaches else latest.remove(listener)
            publish()
            return kept
        }
    }

    /** The listeners that left with a pending write kept: what a wait started now covers (R2-07). */
    fun detachedNames(): Map<String, Long> = synchronized(latest) { detached.toMap() }

    /** Firestore sent what [names] kept (each detach, not each name): it no longer counts; a newer detach stays. */
    fun settle(names: Map<String, Long>) {
        synchronized(latest) {
            names.filter { (name, detach) -> detached[name] == detach }.keys.forEach {
                latest.remove(it)
                detached.remove(it)
            }
            publish()
        }
    }

    fun clear() {
        synchronized(latest) {
            latest.clear()
            detached.clear()
            publish()
        }
    }

    private fun publish() {
        state.value = latest.values.any { it }
    }
}

/**
 * [listener] is gone (M2-35.1, R1-01). A pending write it saw stays in Firestore's queue and counts as unsent (L19).
 * When [sent] says Firestore has sent every write queued now, it and the other kept writes no longer count, or the
 * offline bar would stay for ever. A failed wait (user changed, instance ended) keeps them: sign-out still asks.
 */
fun UnsentChanges.detachUntilSent(
    listener: String,
    scope: CoroutineScope,
    sent: suspend () -> Boolean,
) {
    if (!detach(listener)) return
    val covered = detachedNames()
    scope.launch { if (sent()) settle(covered) }
}
