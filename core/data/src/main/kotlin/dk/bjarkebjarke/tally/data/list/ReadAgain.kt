package dk.bjarkebjarke.tally.data.list

import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.TaskCompletionSource
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.MetadataChanges
import dk.bjarkebjarke.tally.data.household.started
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.data.session.awaitRoom
import dk.bjarkebjarke.tally.data.session.leftWithRoom
import dk.bjarkebjarke.tally.data.session.notListening
import dk.bjarkebjarke.tally.data.session.snapshots
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/** How often a refused change is read back in all, before it is told of as not saved. */
internal const val READ_TRIES = 5

/** The wait before each further read: a client that just lost its connection first has to notice. */
internal const val READ_AGAIN_MS = 1_000L

/** How often a wait for the connection looks whether to go on: an instance a sign-out terminates tells nothing. */
private const val LOOK_MS = 30_000L

/**
 * [first], a read-back after a denial, and when it is not [answered] (no connection), the same [read] made again each
 * time the server is [reached], [READ_TRIES] times in all: the first answer, or the last failure. Null, and nothing
 * more read, once [follows] is false, as another user signed in or a sign-out came between, or the server cannot be
 * [reached] any more.
 */
internal suspend fun <T> readAgain(
    first: Task<T>,
    follows: () -> Boolean,
    answered: (Task<T>) -> Boolean,
    reached: suspend () -> Boolean,
    read: () -> Task<T>,
): Task<T>? {
    var last: Task<T>? = first
    var tries = 1
    while (last != null && !answered(last) && tries++ < READ_TRIES) {
        delay(READ_AGAIN_MS)
        var there: Boolean? = null
        while (there == null && follows()) there = withTimeoutOrNull(LOOK_MS) { reached() }
        last = if (there == true && follows()) read().ended() else null
    }
    return last.takeIf { follows() }
}

/** [this], once it ended, however it did. */
internal suspend fun <T> Task<T>.ended(): Task<T> =
    suspendCancellableCoroutine { waiting ->
        addOnCompleteListener(Runnable::run) { waiting.resume(it) }
    }

/**
 * The [read]-back after the denial of a write [uid] made on [db], for [then], on the main thread: its answer, or its
 * failure when it was not answered however often it was made again (M2-322, [readAgain]); null when there is nothing to
 * follow, as another user signed in or a sign-out came between. With it, whether it is late: not the first read.
 * A sign-out waits for it all the while, or asks (M2-323).
 */
internal fun <T> FirestoreSession.readBack(
    auth: FirebaseAuth,
    uid: String,
    db: FirebaseFirestore,
    read: () -> Task<T>,
    then: (Task<T>?, late: Boolean) -> Unit,
) {
    val current = { current(auth, uid, db) }
    awaitedAtSignOut(started(read)) { first ->
        if (first.answered() || !current()) {
            then(first.takeIf { current() }, false)
        } else {
            val last = TaskCompletionSource<Task<T>?>()
            awaitedAtSignOut(last.task) { then(it.result.takeIf { current() }, true) }
            settling.launch { last.setResult(againFrom(first, current, uid, db, read)) }
        }
    }
}

/** As the other [readBack], for a caller that suspends, and that a sign-out waits for itself ([ListDelete]). */
internal suspend fun <T> FirestoreSession.readBack(
    auth: FirebaseAuth,
    uid: String,
    db: FirebaseFirestore,
    read: () -> Task<T>,
): Task<T>? = againFrom(started(read).ended(), { current(auth, uid, db) }, uid, db, read)

/** [readAgain] of [read] on [db], each time the server answers for [uid]. */
private suspend fun <T> FirestoreSession.againFrom(
    first: Task<T>,
    current: () -> Boolean,
    uid: String,
    db: FirebaseFirestore,
    read: () -> Task<T>,
): Task<T>? = readAgain(first, current, { it.answered() }, { reached(db, uid) }) { started(read) }

/**
 * Waits until the server answers for the user's own doc, which the app listens to anyway: at once with a connection. On
 * a full phone it may not, so there must be room first, which the read after this needs too (M2-372.3.1). False on an
 * instance a sign-out terminated.
 */
private suspend fun FirestoreSession.reached(
    db: FirebaseFirestore,
    uid: String,
): Boolean =
    try {
        awaitRoom()
        snapshots { db.document("users/$uid").addSnapshotListener(MetadataChanges.INCLUDE, it).leftWithRoom(this) }
            .first { !it.metadata.isFromCache }
        true
    } catch (expected: FirebaseFirestoreException) {
        !notListening(expected) // a denial is an answer too
    }
