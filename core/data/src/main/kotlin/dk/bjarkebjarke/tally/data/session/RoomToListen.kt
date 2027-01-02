package dk.bjarkebjarke.tally.data.session

import com.google.android.gms.tasks.Task
import com.google.firebase.firestore.EventListener
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.ListenerRegistration
import dk.bjarkebjarke.tally.data.list.emitUntil
import dk.bjarkebjarke.tally.domain.list.FreeSpace
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.launch

/**
 * Whether the phone has room for Firestore to start or stop a listener (M2-372.3): it writes to its own files then,
 * which would end the app as a change does ([hasRoom]). So it does for what it reads from the server, as the
 * update gate does (M2-372.3.1). Nobody is told, as the user changed nothing.
 */
internal fun FirestoreSession.roomToListen(): Boolean = FreeSpace.enough(freeSpace())

/** True once there is [roomToListen], at once or by a look each [ROOM_MS]: nothing tells of freed space. */
internal suspend fun FirestoreSession.awaitRoom(): Boolean {
    while (!roomToListen()) delay(ROOM_MS)
    return true
}

internal const val ROOM_MS = 1_000L // short, as a list opened on a full phone shows no change until then

/**
 * This registration, which once removed stays with the client while there is no [roomToListen]. A listener on the same
 * query beside it writes nothing.
 */
internal fun ListenerRegistration.leftWithRoom(session: FirestoreSession) =
    ListenerRegistration {
        if (session.roomToListen()) remove() else session.settling.launch { if (session.awaitRoom()) remove() }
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
    followedWithRoom(
        snapshots { told -> read()?.addOnSuccessListener { told.onEvent(it, null) }?.let { NOTHING } },
        snapshots { register(it)?.leftWithRoom(this) },
    )

/**
 * [live], which starts a listener, once there is [roomToListen]; until then the first value of [copy], which reads the
 * phone's copy. A [copy] that fails, as [told] does for a document the phone does not know, is not waited with: [live]
 * starts at once, and fails too when nobody is signed in or a sign-out terminated the instance.
 */
internal fun <S : Any> FirestoreSession.followedWithRoom(
    copy: Flow<S>,
    live: Flow<S>,
): Flow<S> =
    flow {
        if (!roomToListen()) {
            // it ends after that one, so a write it saw unsent counts till it is sent, not till there is room
            val shown = flow { emitUntil(copy.take(1), ::awaitRoom) }
            emitAll(shown.catch { if (it !is FirebaseFirestoreException) throw it })
        }
        emitAll(live)
    }

/** Tells [listener] what this read of the phone's copy finds, or how it failed: a registration with nothing to end. */
internal fun <S : Any> Task<S>.told(listener: EventListener<S>): ListenerRegistration {
    addOnSuccessListener { listener.onEvent(it, null) }
    addOnFailureListener { listener.onEvent(null, it as? FirebaseFirestoreException) }
    return NOTHING
}

private val NOTHING = ListenerRegistration {}
