package dk.bjarkebjarke.tally.data.list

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
import dk.bjarkebjarke.tally.domain.list.SeenList
import kotlinx.coroutines.tasks.await

/**
 * The `deleting` flag of a shared [list] (M2-330.1, LIST-04.3), sent as the Leave's writes are ([sendIfStillMeant]):
 * one attempt that is never queued, so it cannot land after the connection was gone for hours and take with it what
 * others added meanwhile. One that hangs on its way can still land later, so it is only of the list as [shown], the
 * phone's copy when the user deleted it ([SeenList]): every add, tick and removal moves the list's `updatedAt`.
 * It goes past the phone's write queue, so what that holds is sent first: a change queued before the delete would be
 * refused after it.
 */
internal class SharedListFlag(
    private val session: FirestoreSession,
    private val list: DocumentReference,
    private val shown: DocumentSnapshot,
) {
    /** The list as [shown] with its items, known from the first [send]; one sent again is compared with it too. */
    private var seen: SeenList? = null

    /**
     * Returns once the server holds the flag; throws any failure as Firestore's. The server's list is read in the
     * transaction alone: the listeners of the open list answer any other read, and can lag (M2-299).
     */
    suspend fun send() {
        val seen = seen ?: asShown().also { seen = it }
        if (!session.queuedSent()) throw FirebaseFirestoreException("queued writes not sent", UNAVAILABLE)
        val unchanged =
            StillMeant(listOf(list.path)) { (doc) ->
                val now = ListDocs.toList(doc)
                now != null && seen.isStill(SeenList(ListDocs.written(doc), now.itemCount, now.haveCount))
            }
        sendIfStillMeant(list.firestore, unchanged) { it.update(list, ListPayloads.deleting().toFirestore()) }
    }

    /** The items are counted, as the count in [shown] can be of a server's answer and hold what is not read here. */
    private suspend fun asShown(): SeenList {
        val items = started { list.collection("items").get(Source.CACHE) }.await().documents
        return SeenList(ListDocs.written(shown), items.size, items.count { it.getBoolean(HAVE) == true })
    }
}

/** The list was changed or deleted since the phone read it: before the transaction's read, or after it. */
internal fun FirebaseFirestoreException.isConflict() = code in setOf(ABORTED, FAILED_PRECONDITION, NOT_FOUND)
