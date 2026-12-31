package dk.bjarkebjarke.tally.data.list

import com.google.firebase.firestore.DocumentSnapshot
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.list.ChangeRecord
import dk.bjarkebjarke.tally.domain.list.KeptLists
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.TallyList

/** What an item change was planned on, and so what becomes of it (M2-128.4.2.2.5). */
internal enum class Planned {
    /** The phone's copy of its item, or none for an add or an Undo: not held. */
    Copy,

    /** The item as it is kept ([keptItem]), the copy having none: held if something gives it back, else queued. */
    Kept,

    /** Nothing, as the copy is so already: held as [Kept], else only numbered, so an older change does not undo it. */
    Copied,
}

/** The open list as a change of its items is planned on it ([KeptLists.plannedOn]). */
internal suspend fun FirestoreSession.openList(listId: String): TallyList? {
    val copy = cachedList(listId) // before the kept one: a denial is noted before the copy is without the list
    return keptLists.plannedOn(listId, copy)
}

/** [itemId] as it is kept of a new list the server refused, with what the user changed; null when it is not. */
internal fun FirestoreSession.keptItem(
    listId: String,
    itemId: String,
): ListItem? =
    keptLists.kept.value[listId]
        ?.items
        ?.find { it.id == itemId }

/**
 * The [item] a change is planned on: [doc], the phone's copy of it, or null, then as it is kept ([keptItem]). [shown]:
 * as it was kept before the copy was read, which may have got a change held here since; else [item].
 */
internal class PlannedOn(
    val item: ListItem,
    val doc: DocumentSnapshot?,
    val shown: ListItem,
) {
    val planned get() = if (doc == null) Planned.Kept else Planned.Copy
}

/** What a change of [itemId] is planned on; null when it is neither in the phone's copy nor kept. */
internal suspend fun FirestoreSession.plannedOn(
    listId: String,
    itemId: String,
): PlannedOn? {
    val before = keptItem(listId, itemId)
    val doc = cached { items(listId).document(itemId.ifBlank { UNKNOWN }) }
    val copy = doc?.let(::item)
    return (copy ?: keptItem(listId, itemId))?.let { PlannedOn(it, doc.takeIf { copy != null }, before ?: it) }
}

/**
 * What the Undo of a removal is planned on: the open [list], null when it is not there, whether the phone's copy has
 * the item ([there]), and the [item] to bring back.
 */
internal class UndonePlan(
    val list: TallyList?,
    val there: Boolean,
    val item: ListItem,
)

/**
 * The [UndonePlan] of [deleted] on the copy as it is now. It is read again when a removal was queued meanwhile: the
 * check of the refused one may have sent it again, so what was read before it has the item that this removal takes
 * (M2-407). An Undo planned on that would find the item on the server and write nothing, and the removal lands after.
 * The item is brought back as it was read last. Nothing may suspend from here till the Undo is noted.
 */
internal suspend fun FirestoreSession.undonePlan(
    listId: String,
    deleted: ListItem,
    commits: ItemCommits,
): UndonePlan {
    var item = deleted
    while (true) {
        val removals = commits.removals
        val list = cachedList(listId)
        val there = broughtBack(list, deleted, commits.record)
        item = there ?: item
        if (commits.removals == removals) return UndonePlan(list, there != null, item)
    }
}

/** [deleted] as its Undo brings it back when the phone's copy of [list] has it ([KeptLists.latest]), or null. */
internal suspend fun FirestoreSession.broughtBack(
    list: TallyList?,
    deleted: ListItem,
    record: ChangeRecord,
): ListItem? {
    val doc = if (list == null) return null else cached { items(list.id).document(deleted.id) }
    return doc?.let(::item)?.let { keptLists.latest(list.id, it, record, addedAt(doc) == null, deleted) }
}
