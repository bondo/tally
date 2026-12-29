package dk.bjarkebjarke.tally.data.list

import com.google.firebase.firestore.DocumentSnapshot
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.list.ChangeRecord
import dk.bjarkebjarke.tally.domain.list.KeptLists
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.TallyList
import dk.bjarkebjarke.tally.domain.list.with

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

/** [item], as [doc] in the phone's copy is, with what is held here of it, by the [record] ([KeptLists.latest]). */
internal fun FirestoreSession.latest(
    listId: String,
    item: ListItem,
    doc: DocumentSnapshot,
    record: ChangeRecord,
): ListItem = keptLists.latest(listId, item, record.after(listId, item.id, 0), queued = addedAt(doc) == null)

/**
 * [deleted] as its Undo brings it back while the phone's copy of [list] has it, which it may only as the server
 * refused the removal: with what was changed here since that, as it is now ([latest]); null when the copy has it not.
 */
internal suspend fun FirestoreSession.copied(
    list: TallyList?,
    deleted: ListItem,
    record: ChangeRecord,
): ListItem? {
    if (list == null) return null
    val doc = cached { items(list.id).document(deleted.id) }
    val item = doc?.let(::item)
    val since = record.afterRemoval(list.id, deleted.id, Long.MAX_VALUE).set
    return if (item == null) null else deleted.with(latest(list.id, item, doc, record), since)
}
