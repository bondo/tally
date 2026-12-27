package dk.bjarkebjarke.tally.data.session

import dk.bjarkebjarke.tally.domain.list.DeniedWrite
import dk.bjarkebjarke.tally.domain.list.FreeSpace
import dk.bjarkebjarke.tally.domain.list.ItemDenial

/**
 * Whether the phone has room for one more change, of [itemId] on [listId] or of the list itself when null; asked
 * before each is noted or handed to Firestore, which would end the app (M2-372). If not, the change is not made, and
 * is told of as not saved ([FirestoreSession.told]). Another app can still take the space right after.
 */
internal fun FirestoreSession.hasRoom(
    listId: String,
    itemId: String?,
): Boolean {
    val room = FreeSpace.enough(freeSpace())
    if (!room) told.tryEmit(ItemDenial(listId, itemId, DeniedWrite.Rejected))
    return room
}
