package dk.bjarkebjarke.tally.data.list

import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.QuerySnapshot
import dk.bjarkebjarke.tally.domain.list.DeniedLists
import dk.bjarkebjarke.tally.domain.list.ListDenial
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
 * M2-128.4.2: what an open list shows of each state of its copy ([openState]), by how this phone's own create of it
 * stands ([DeniedLists.creates]). What was refused with that create has left the copy but stays on the screen: the
 * items [before] it, or the whole list while the copy has none; once the create is given back, each till the copy has
 * it again, and all till the server's items are read (synced). Opened only then, a list shows its copy alone.
 */
internal class ShownList {
    private var before: OpenList.Open? = null
    private var refused = false

    fun next(
        create: ListDenial?,
        now: OpenList,
        synced: Boolean = false,
    ): OpenList {
        refused = create == ListDenial.Held || (refused && create == null && !synced && now != OpenList.AccessLost)
        if (!refused) before = now as? OpenList.Open
        return when {
            create == ListDenial.Lost -> lostState(create)
            !refused -> now
            now is OpenList.Open -> now.withRefused(again = create == null)
            else -> before ?: OpenList.Loading
        }
    }

    private fun OpenList.Open.withRefused(again: Boolean): OpenList.Open {
        val there = items.mapTo(HashSet(), ListItem::id)
        val missing = before?.items.orEmpty().filter { it.id !in there }
        if (again) before = before?.copy(items = missing)
        return copy(items = items + missing)
    }
}

/** How an open list that cannot be read ends, by how this phone's own create of it stands. */
internal fun lostState(create: ListDenial?): OpenList =
    if (create == ListDenial.Lost) OpenList.NeverSaved else OpenList.AccessLost

/** The items of [snapshot] without one this phone has a write of unsent: what the server holds (a read shows both). */
internal fun serverItems(snapshot: QuerySnapshot): List<ListItem> =
    snapshot.documents.filterNot { it.metadata.hasPendingWrites() }.mapNotNull(::item)
