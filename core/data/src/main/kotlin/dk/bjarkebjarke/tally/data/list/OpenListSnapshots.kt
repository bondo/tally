package dk.bjarkebjarke.tally.data.list

import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.DocumentSnapshot.ServerTimestampBehavior
import com.google.firebase.firestore.QuerySnapshot
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.list.DeniedLists
import dk.bjarkebjarke.tally.domain.list.KeptItems
import dk.bjarkebjarke.tally.domain.list.KeptLists
import dk.bjarkebjarke.tally.domain.list.ListCopy
import dk.bjarkebjarke.tally.domain.list.ListDenial
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.OpenList
import dk.bjarkebjarke.tally.domain.list.TallyList

/**
 * What an open list shows of its list doc [doc] and its items [snap] ([FirestoreItems.open]): Loading while the copy
 * has no list doc, or holds none of the items of a list with items (an empty copy has not read them); AccessLost when
 * the list doc is gone or being deleted. [read] gives the items of [snap] ([itemsRead]).
 */
internal fun openState(
    doc: DocumentSnapshot,
    snap: QuerySnapshot,
    read: (QuerySnapshot) -> ReadItems,
): OpenList {
    val list = doc.takeIf(DocumentSnapshot::exists)?.let(ListDocs::toList)?.takeUnless(TallyList::deleting)
    return when {
        list == null && doc.metadata.isFromCache && !doc.exists() -> OpenList.Loading
        list == null -> OpenList.AccessLost
        snap.isEmpty && snap.metadata.isFromCache && list.itemCount > 0 -> OpenList.Loading
        else -> read(snap).let { OpenList.Open(list, it.items, it.unconfirmed) }
    }
}

/** The items of one items snapshot, and the ids of those the server has not set `createdAt` of yet ([unconfirmed]). */
internal class ReadItems(
    val items: List<ListItem>,
    val unconfirmed: Set<String>,
)

/**
 * Reads the items of one open list's snapshots: each snapshot once, so a report of the list doc alone reads no item,
 * and an item that did not change stays the same object, so its row is not drawn again ([KeptItems]).
 */
internal fun itemsRead(): LastRead<QuerySnapshot, ReadItems> {
    val kept = KeptItems()
    return LastRead { ReadItems(kept.keep(it.documents.mapNotNull(::item)), unconfirmed(it)) }
}

/** The items of [snapshot] the server has not set `createdAt` of yet: the copy holds this phone's estimate. */
internal fun unconfirmed(snapshot: QuerySnapshot): Set<String> =
    snapshot.documents
        .filter {
            it.getTimestamp(
                CREATED_AT,
                ServerTimestampBehavior.NONE,
            ) == null
        }.map { it.id }
        .toSet()

/**
 * M2-128.4.2: what the screen gets of [state], an open list's ([openState]), by how this phone's own [create] of the
 * list stands ([DeniedLists.creates]). While the server refused that and it is sent again, the copy may have no list:
 * then nothing (null), so the list stays as shown. Refused for good, it ends as a list that was never saved.
 */
internal fun shownState(
    create: ListDenial?,
    state: OpenList,
): OpenList? =
    when {
        create == ListDenial.Lost -> OpenList.NeverSaved
        create == ListDenial.Held && state !is OpenList.Open -> null
        else -> state
    }

/**
 * Tells the session what the phone's copy of the open list [listId] is now, [state] ([openState]) and its items [snap]
 * ([KeptLists.seen]); [synced]: as [ListCopy.synced], [waiting]: by the ids of a list and an item. How this phone's own
 * create of the list stands, as it was told of too.
 */
internal fun FirestoreSession.seen(
    listId: String,
    state: OpenList,
    snap: QuerySnapshot,
    synced: Boolean,
    waiting: (String, String) -> Boolean,
): ListDenial? {
    val create = deniedLists.creates.value[listId]
    val open = state as? OpenList.Open
    val items = open?.items ?: snap.documents.mapNotNull(::item)
    val copy = ListCopy(state, items, synced, open?.unconfirmed ?: unconfirmed(snap))
    keptLists.seen(listId, copy, create) { waiting(listId, it) }
    return create
}

/** The items of [snapshot] without one this phone has a write of unsent: what the server holds (a read shows both). */
internal fun serverItems(snapshot: QuerySnapshot): List<ListItem> =
    snapshot.documents.filterNot { it.metadata.hasPendingWrites() }.mapNotNull(::item)
