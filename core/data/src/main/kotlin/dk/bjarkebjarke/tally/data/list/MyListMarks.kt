package dk.bjarkebjarke.tally.data.list

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.household.started
import dk.bjarkebjarke.tally.data.household.usersDoc
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.data.session.hasRoom
import dk.bjarkebjarke.tally.data.shape.toFirestore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull

/** A cache read takes milliseconds; one on an instance terminated meanwhile never answers. */
private const val CACHE_READ_MS = 2_000L

/**
 * The fields of my list ids, `pinned` and `archived`, in `users/{uid}` of the user Firebase Auth has signed in, on
 * [session]'s instance (M2.md 8.2). [parse] turns a stored value into ids.
 */
internal class MyListMarks(
    private val session: FirestoreSession,
    private val auth: FirebaseAuth,
    private val field: String,
    private val parse: (Any?) -> Set<String>,
) {
    /** The ids, again at every change; empty while signed out or unreadable. */
    fun ids(): Flow<Set<String>> =
        usersDoc(session, auth) { _, doc -> parse(doc.get(field)) }
            .map { it.orEmpty() }
            .distinctUntilChanged()

    /** `users/{uid}`; null when signed out or on a terminated instance (a sign-out is under way). */
    fun doc(): DocumentReference? {
        val uid = auth.currentUser?.uid ?: return null
        return try {
            session.firestore().document("users/$uid")
        } catch (expected: IllegalStateException) {
            null
        }
    }

    /** The ids the phone holds, pending ones too; none when it does not know the doc. */
    suspend fun cached(doc: DocumentReference): Set<String> =
        try {
            withTimeoutOrNull(CACHE_READ_MS) { parse(started { doc.get(Source.CACHE) }.await().get(field)) }
                .orEmpty()
        } catch (expected: FirebaseFirestoreException) {
            emptySet() // an unknown doc, or `started`'s terminated instance: the rules still hold the limit
        }

    /**
     * Queues an `update()` of [fields], the mark of [listId], not awaited: it shows at once and is sent when there is a
     * connection. False when it failed at once, or for want of room on the phone, which is told of ([hasRoom]).
     */
    fun queue(
        doc: DocumentReference,
        listId: String,
        fields: Map<String, Any?>,
    ): Boolean {
        if (!session.hasRoom(listId, null)) return false
        val write = started { doc.update(fields.toFirestore()) }
        return !write.isComplete || write.isSuccessful
    }
}
