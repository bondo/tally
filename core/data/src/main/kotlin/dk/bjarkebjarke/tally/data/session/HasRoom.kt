package dk.bjarkebjarke.tally.data.session

import com.google.android.gms.tasks.Task
import com.google.firebase.firestore.FirebaseFirestoreException
import dk.bjarkebjarke.tally.data.household.started
import dk.bjarkebjarke.tally.domain.list.FreeSpace
import dk.bjarkebjarke.tally.domain.list.ItemDenial

/**
 * Whether the phone has room for one more change, of [itemId] on [listId] or of the list itself when null; asked
 * before each is noted or handed to Firestore, which would end the app (M2-372). If not, the change is not made, and is
 * told of as not saved ([FirestoreSession.told]). Another app can still take the space right after. [lost]: marks the
 * change in the record, if it was sent before, and gives what forgets it once that was shown (M2-213.4).
 */
internal fun FirestoreSession.hasRoom(
    listId: String,
    itemId: String?,
    lost: () -> (() -> Unit) = { {} },
): Boolean {
    val room = FreeSpace.enough(freeSpace())
    if (!room) told.tryEmit(ItemDenial.noRoom(listId, itemId, lost()))
    return room
}

/** Thrown before anything of a change is noted, when the phone has no room for it ([hasRoom]). */
internal class NoRoomException : IllegalStateException("too little free space")

/**
 * [started], once the phone has room for one more write of a change that sends several (M2-372.1.2); else [call] is not
 * made and the task fails as on a lost connection, with [noRoom] true.
 */
internal fun <T> FirestoreSession.startedWithRoom(call: () -> Task<T>): Task<T> =
    started {
        needRoom()
        call()
    }

/** The look of [startedWithRoom], for use in [started]. */
internal fun FirestoreSession.needRoom() {
    if (!FreeSpace.enough(freeSpace())) throw NoRoomException()
}

/**
 * [send] for the user [uid], else [failed]; [noRoom] when the phone has too little free space for a change of theirs
 * (M2-372.1.2). That is looked at before the server is asked, as Firestore writes what it answers on the phone too.
 */
internal suspend fun <R> FirestoreSession.change(
    uid: String?,
    failed: R,
    noRoom: R,
    send: suspend (uid: String) -> R,
): R =
    when {
        uid == null -> failed
        !FreeSpace.enough(freeSpace()) -> noRoom
        else -> send(uid)
    }

/** Whether this is of a write not made for want of room on the phone ([startedWithRoom]). */
internal val FirebaseFirestoreException.noRoom: Boolean get() = cause is NoRoomException
