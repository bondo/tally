package dk.bjarkebjarke.tally.data.list

import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code.ABORTED
import com.google.firebase.firestore.FirebaseFirestoreException.Code.FAILED_PRECONDITION
import com.google.firebase.firestore.FirebaseFirestoreException.Code.NOT_FOUND
import com.google.firebase.firestore.FirebaseFirestoreException.Code.UNAVAILABLE
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.household.StillMeant
import dk.bjarkebjarke.tally.data.household.queuedSent
import dk.bjarkebjarke.tally.data.household.sendIfStillMeant
import dk.bjarkebjarke.tally.data.household.started
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.data.shape.ListPayloads
import dk.bjarkebjarke.tally.data.shape.toFirestore
import kotlinx.coroutines.tasks.await

/**
 * The `deleting` flag of a shared [list] (M2-330.1, LIST-04.3), sent as the Leave's writes are ([sendIfStillMeant]):
 * one attempt that is never queued, so it cannot land after the connection was gone for hours and take with it what
 * others added meanwhile. One that hangs on its way can still land later, so it is only of the list as [shown], the
 * phone's copy when the user deleted it: every add, tick and removal moves the list's `updatedAt`, and one since then
 * refuses the flag.
 * It goes past the phone's write queue, so what that holds is sent first: a change queued before the delete would be
 * refused after it.
 */
internal class SharedListFlag(
    private val session: FirestoreSession,
    private val list: DocumentReference,
    private val shown: DocumentSnapshot,
) {
    /** The `updatedAt` of the list as [shown], known from the first [send]; one sent again is still of that list. */
    private var seen: Timestamp? = null

    /** Returns once the server holds the flag; throws any failure as Firestore's. */
    suspend fun send() {
        val of = seen ?: queueSent().also { seen = it }
        val unchanged =
            StillMeant(listOf(list.path)) { (now) -> now.exists() && now.getTimestamp(UPDATED_AT) == of }
        sendIfStillMeant(list.firestore, unchanged) { it.update(list, ListPayloads.deleting().toFirestore()) }
    }

    /**
     * Sends what the phone has queued, and gives [seen]. A change of this phone still queued as the list was [shown]
     * leaves none, and the answer to it is of after what others did, read here or not. The server's list then counts as
     * the one shown if it has the same items; it is read before them, so an add after this refuses the flag.
     */
    private suspend fun queueSent(): Timestamp? {
        val at = shown.getTimestamp(UPDATED_AT)
        val items = if (at == null) itemIds(Source.CACHE) else null
        if (!session.queuedSent()) throw FirebaseFirestoreException("queued writes not sent", UNAVAILABLE)
        if (items == null) return at
        val now = started { list.get(Source.SERVER) }.await()
        if (itemIds(Source.SERVER) != items) throw FirebaseFirestoreException("other items than shown", ABORTED)
        return now.getTimestamp(UPDATED_AT)
    }

    private suspend fun itemIds(source: Source): Set<String> =
        started { list.collection("items").get(source) }.await().documents.mapTo(mutableSetOf()) { it.id }
}

/** The list was changed or deleted since the phone read it: before the transaction's read, or after it. */
internal fun FirebaseFirestoreException.isConflict() = code in setOf(ABORTED, FAILED_PRECONDITION, NOT_FOUND)
