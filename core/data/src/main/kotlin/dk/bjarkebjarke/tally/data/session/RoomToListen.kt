package dk.bjarkebjarke.tally.data.session

import com.google.android.gms.tasks.Task
import com.google.firebase.firestore.EventListener
import com.google.firebase.firestore.ListenerRegistration
import dk.bjarkebjarke.tally.data.list.emitUntil
import dk.bjarkebjarke.tally.domain.list.FreeSpace
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.launch

/**
 * Whether the phone has room for Firestore to start or stop a listener (M2-372.3): it writes to its own files then,
 * which would end the app as a change does ([hasRoom]). Nobody is told, as the user changed nothing.
 */
internal fun FirestoreSession.roomToListen(): Boolean = FreeSpace.enough(freeSpace())

/** Returns once there is [roomToListen], at once or by a look each [ROOM_MS]: nothing tells of freed space. */
private suspend fun FirestoreSession.awaitRoom() {
    while (!roomToListen()) delay(ROOM_MS)
}

/** Short, as a list opened on a full phone shows no change until then. */
internal const val ROOM_MS = 1_000L

/**
 * This registration, which once removed stays with the client while there is no [roomToListen]. A listener on the same
 * query beside it writes nothing.
 */
internal fun ListenerRegistration.leftWithRoom(session: FirestoreSession) =
    ListenerRegistration {
        if (session.roomToListen()) {
            remove()
        } else {
            session.settling.launch {
                session.awaitRoom()
                remove()
            }
        }
    }

/**
 * [register]'s listener as [snapshots], left [leftWithRoom]. While there is no [roomToListen] it does not start: first
 * comes what [read] finds in the phone's copy, once, and nothing when that knows no such document. A listener on the
 * copy is no way out, as Firestore notes each query that is listened to. Null for [read] or [register]: nobody is
 * signed in.
 */
internal fun <S : Any> FirestoreSession.listening(
    read: () -> Task<S>?,
    snapshots: ((EventListener<S>) -> ListenerRegistration?) -> Flow<S> = { snapshots(register = it) },
    register: (EventListener<S>) -> ListenerRegistration?,
): Flow<S> =
    flow {
        if (!roomToListen()) {
            // it ends after that one, so a write it saw unsent counts till it is sent, not till there is room
            val once = snapshots { told -> read()?.addOnSuccessListener { told.onEvent(it, null) }?.let { NOTHING } }
            emitUntil(once.take(1)) {
                awaitRoom()
                true
            }
        }
        emitAll(snapshots { register(it)?.leftWithRoom(this@listening) })
    }

private val NOTHING = ListenerRegistration {}
