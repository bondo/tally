package dk.bjarkebjarke.tally.data.list

import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.QuerySnapshot
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.OpenList
import dk.bjarkebjarke.tally.domain.list.TallyList

/**
 * What an open list shows of its list doc [doc] and its items [snap] ([FirestoreItems.open]): Loading while the copy
 * has no list doc, or holds none of the items of a list with items (an empty copy has not read them); AccessLost when
 * the list doc is gone or being deleted.
 */
internal fun openState(
    doc: DocumentSnapshot,
    snap: QuerySnapshot,
): OpenList {
    val read = doc.takeIf(DocumentSnapshot::exists)?.let(ListDocs::toList)?.takeUnless(TallyList::deleting)
    return when {
        read == null && doc.metadata.isFromCache && !doc.exists() -> OpenList.Loading
        read == null -> OpenList.AccessLost
        snap.isEmpty && snap.metadata.isFromCache && read.itemCount > 0 -> OpenList.Loading
        else -> OpenList.Open(read, snap.documents.mapNotNull(::item))
    }
}

/**
 * M2-128.4.2: what an open list shows while the server refused its create and it is sent again: [now], the phone's
 * copy, with the items of [before] that were refused with the list and so left that copy; [before], the list as last
 * shown, while the copy has no list either.
 */
internal fun whileRefused(
    before: OpenList.Open?,
    now: OpenList,
): OpenList = before ?: now

/** The items of [snapshot] without one this phone has a write of unsent: what the server holds (a read shows both). */
internal fun serverItems(snapshot: QuerySnapshot): List<ListItem> =
    snapshot.documents.filterNot { it.metadata.hasPendingWrites() }.mapNotNull(::item)
