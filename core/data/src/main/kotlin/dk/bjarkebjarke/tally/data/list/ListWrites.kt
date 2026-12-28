package dk.bjarkebjarke.tally.data.list

import com.google.firebase.firestore.FieldPath
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.household.started
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.list.TallyList
import kotlinx.coroutines.tasks.await

/** What [FirestoreLists] checks before a write and reads after one (M2-80, M2-333). */
internal object ListWrites {
    /** M2-80: the caller's own list that is not being deleted but has a newer schemaVersion; nothing is written. */
    fun readOnly(
        list: TallyList,
        uid: String,
    ): Boolean = list.createdBy == uid && !list.deleting && !list.editable

    /**
     * [uid]'s list [listId] read again into the phone's copy, which a transaction skips. By a query the app has no
     * listener on: those of the open list would answer a read of the document, and can lag (M2-299).
     */
    suspend fun cached(
        session: FirestoreSession,
        uid: String,
        listId: String,
    ) {
        try {
            started {
                session
                    .firestore()
                    .collection("lists")
                    .whereEqualTo("createdBy", uid)
                    .whereEqualTo(FieldPath.documentId(), listId)
                    .get(Source.SERVER)
            }.await()
        } catch (expected: FirebaseFirestoreException) {
            // written; the listeners bring the copy up to date once the server answers
        }
    }
}
