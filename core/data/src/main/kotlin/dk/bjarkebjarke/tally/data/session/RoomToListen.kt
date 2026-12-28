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
import kotlinx.coroutines.launch

/**
 * Whether the phone has room for Firestore to start or stop a listener (M2-372.3): it writes to its own files then,
 * which would end the app as a change does ([hasRoom]). Nobody is told, as the user changed nothing.
 */
internal fun FirestoreSession.roomToListen(): Boolean = FreeSpace.enough(freeSpace())

/** Returns once there is [room], at once or by a look each [ROOM_MS]: nothing tells of freed space. */
internal suspend fun awaitRoom(room: () -> Boolean) {
    while (!room()) delay(ROOM_MS)
}

/** Short, as a list opened on a full phone shows no change until then. */
internal const val ROOM_MS = 1_000L

/** This registration, which once removed stays with the client while there is no [roomToListen]. */
internal fun ListenerRegistration.leftWithRoom(session: FirestoreSession) =
    ListenerRegistration {
        if (session.roomToListen()) {
            remove()
        } else {
            session.settling.launch {
                awaitRoom(session::roomToListen)
                remove()
            }
        }
    }

/**
 * [listener], and before it, while it [mustWait] for [roomToListen], [once]: a read of the phone's copy ([readOnce]).
 * A listener on the copy is no way out, as Firestore notes each query that is listened to.
 */
internal fun <S : Any> FirestoreSession.listening(
    once: Flow<S>,
    listener: Flow<S>,
    mustWait: () -> Boolean = { !roomToListen() },
): Flow<S> =
    flow {
        if (mustWait()) {
            emitUntil(once) {
                awaitRoom(::roomToListen)
                true
            }
        }
        emitAll(listener)
    }

/** Tells [listener] what [read] finds in the phone's copy, once; nothing when that holds no such document. */
internal fun <S : Any> readOnce(
    read: () -> Task<S>,
    listener: EventListener<S>,
): ListenerRegistration {
    read().addOnSuccessListener { listener.onEvent(it, null) }
    return ListenerRegistration {}
}
