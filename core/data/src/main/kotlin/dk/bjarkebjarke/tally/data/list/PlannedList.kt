package dk.bjarkebjarke.tally.data.list

import com.google.firebase.firestore.DocumentSnapshot
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.list.TallyList

/** The [list] a rename or a delete is planned on: [doc], the phone's copy of it, or null, then as it is kept. */
internal class PlannedList(
    val doc: DocumentSnapshot?,
    val list: TallyList?,
)

/**
 * What a rename or a delete of [listId] is planned on (M2-128.4.2.2.3), as [plannedOn] for its items: the phone's copy
 * (the overview's listeners put every visible list there), or, when that has none, what is kept of a new list the
 * server refused. Null when neither has it, or when the copy has it as being deleted. The copy is read first, as a
 * denial is noted before that is without the list; and again when nothing is kept, as the list may have come back to
 * the copy in between, and is then kept no more. The copy of an instance a sign-out terminated has nothing; a change
 * planned there on the kept list fails when it is queued.
 */
internal suspend fun FirestoreSession.plannedList(listId: String): PlannedList? {
    val kept = { keptLists.kept.value[listId]?.let { PlannedList(null, it.list) } }
    return (copiedList(listId) ?: kept() ?: copiedList(listId))
        ?.takeUnless { it.doc?.getBoolean(ListDeletePass.DELETING) == true }
}

private suspend fun FirestoreSession.copiedList(listId: String): PlannedList? =
    cached { list(listId) }?.let { PlannedList(it, ListDocs.toList(it)) }
