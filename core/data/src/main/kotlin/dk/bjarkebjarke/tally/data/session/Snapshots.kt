package dk.bjarkebjarke.tally.data.session

import com.google.firebase.firestore.EventListener
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.SnapshotMetadata
import dk.bjarkebjarke.tally.data.list.ListenerGate
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate

/**
 * [register]'s listener as a conflated flow of its latest snapshot: how the data layer follows a document or a query
 * (M2-214). It ends with a [FirebaseFirestoreException]: the listener's error, or [NOT_LISTENING] when
 * [register] gave none (nobody is signed in) or threw on the instance a sign-out terminated. Only the registration is
 * guarded, which does not suspend, so the IllegalStateException is never a CancellationException.
 *
 * [seen] gets each snapshot on the listener's thread, and never after [gone], which runs once, when the
 * flow ends as above or its collector stops.
 */
internal fun <S : Any> snapshots(
    seen: (S) -> Unit = {},
    gone: () -> Unit = {},
    register: (EventListener<S>) -> ListenerRegistration?,
): Flow<S> =
    callbackFlow {
        val gate = ListenerGate()
        val listener =
            EventListener<S> { snapshot, error ->
                if (error != null) {
                    close(error)
                } else if (snapshot != null) {
                    gate.report { seen(snapshot) }
                    trySend(snapshot)
                }
            }
        val registration =
            try {
                register(listener)
            } catch (expected: IllegalStateException) {
                null
            }
        if (registration == null) {
            close(FirebaseFirestoreException(NOT_LISTENING, FirebaseFirestoreException.Code.ABORTED))
        }
        awaitClose {
            registration?.remove()
            gate.close(gone)
        }
    }.conflate()

/**
 * [snapshots] that report each `hasPendingWrites` to the session under [key] (M2.md L19), and to [report]. Once the
 * flow has ended, a write it saw pending counts as unsent until it is sent ([FirestoreSession.detachUnsent]).
 */
internal fun <S : Any> FirestoreSession.reportedSnapshots(
    key: String,
    metadata: (S) -> SnapshotMetadata,
    report: (Boolean) -> Unit = {},
    register: (EventListener<S>) -> ListenerRegistration?,
): Flow<S> =
    snapshots(
        seen = {
            val pending = metadata(it).hasPendingWrites()
            report(pending)
            unsent.report(key, pending)
        },
        gone = { detachUnsent(key) },
        register = register,
    )

internal const val NOT_LISTENING = "not listening"

/** Whether [failure] is [snapshots]' end for a listener never registered: the user's doc then asks again (M2-107.1). */
internal fun notListening(failure: Throwable) = failure.message == NOT_LISTENING
