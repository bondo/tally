package dk.bjarkebjarke.tally.data.session

import dk.bjarkebjarke.tally.domain.list.FreeSpace
import dk.bjarkebjarke.tally.domain.list.ItemDenial

/**
 * Whether the phone has room for one more change, of [itemId] on [listId]; asked before each is noted or handed
 * to Firestore, which would end the app (M2-372). If not, the change is not made, and is told of as not saved
 * ([FirestoreSession.told]). Another app can still take the space right after.
 */
internal fun FirestoreSession.hasRoom(
    listId: String,
    itemId: String,
): Boolean {
    val room = FreeSpace.enough(freeSpace())
    if (!room) told.tryEmit(ItemDenial.noRoom(listId, itemId))
    return room
}

/** Thrown before anything of a change is noted, when the phone has no room for it ([hasRoom]). */
internal class NoRoomException : IllegalStateException("too little free space")
