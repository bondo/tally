package dk.bjarkebjarke.tally.data.list

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.household.started
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.list.ItemAdd
import kotlinx.coroutines.tasks.await

/**
 * The failure message of an [add] to [listId] on the phone of [session] that did not answer Added (#1258): whether a
 * user is signed in and what the phone's copy says of the list, as `FirestoreItems.add` reads both. Read after the add,
 * so the copy can have changed since. A healthy list here means the failure was passing, or the queueing of the add
 * threw on a terminated instance: the report cannot tell which.
 */
internal suspend fun addReport(
    add: ItemAdd,
    session: FirestoreSession,
    auth: FirebaseAuth,
    listId: String,
): String {
    val copy =
        try {
            describe(started { session.list(listId).get(Source.CACHE) }.await())
        } catch (expected: FirebaseFirestoreException) {
            "not read: ${expected.code} ${expected.message}"
        }
    return "$add; signed in: ${auth.currentUser != null}; copy: $copy"
}

private fun describe(doc: DocumentSnapshot): String =
    if (doc.exists()) {
        "kind=${doc.get("kind")}, name=${doc.get("name")}, deleting=${doc.get("deleting")}, " +
            "from cache: ${doc.metadata.isFromCache}, pending writes: ${doc.metadata.hasPendingWrites()}"
    } else {
        "no such list"
    }
