package dk.bjarkebjarke.tally.data.list

import com.google.firebase.firestore.EventListener
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code
import com.google.firebase.firestore.ListenSource
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.SnapshotMetadata
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.data.session.reportedSnapshots
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.retryWhen

/**
 * [register]'s listener on the server, again after a denial while [local] had a write unsent since it began; until
 * the queued writes are sent it shows the phone's own copy (#790 R2-04), and so till a denied create of the list is
 * answered for good (M2-128.4.2). [report] gets each `hasPendingWrites`.
 *
 * The open list's other listeners stay registered meanwhile (M2-176, #1264): the Firestore client (27.2.0) does not
 * count the denial of a listen removed before it came as its answer, takes the server's snapshot for that answer
 * when the query is listened to again, and drops it, so the list stays empty. So [UnansweredListens] keeps the
 * listener a collector leaves till its answer (M2-176.1). A denial that may answer such a listen from before this
 * one says nothing of the list now: the listener asks again.
 */
internal fun <S : Any> FirestoreSession.followed(
    key: String,
    metadata: (S) -> SnapshotMetadata,
    local: UnsentSince,
    report: (Boolean) -> Unit = {},
    register: (ListenSource, EventListener<S>) -> ListenerRegistration,
): Flow<S> =
    flow {
        var mark = 0
        var joined = false
        val server =
            reportedSnapshots(key, metadata, report) {
                report(false) // a new listener of the list doc tells by its first snapshot, at once
                mark = local.mark()
                joined = unanswered.on(key)
                unanswered.register(key, { snap -> metadata(snap).isFromCache }, it) { listener ->
                    register(ListenSource.DEFAULT, listener)
                }
            }
        val copy = reportedSnapshots(key, metadata, report) { register(ListenSource.CACHE, it) }
        emitAll(
            server.retryWhen { cause, _ ->
                when {
                    cause !is FirebaseFirestoreException -> false
                    joined && cause.code == Code.PERMISSION_DENIED -> true
                    local.since(mark) -> emitUntil(copy, ::awaitPendingWrites)
                    else -> emitTillCreated(local.listId, deniedLists.creates, copy)
                }
            },
        )
    }
