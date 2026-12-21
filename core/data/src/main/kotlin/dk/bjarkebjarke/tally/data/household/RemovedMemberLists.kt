package dk.bjarkebjarke.tally.data.household

import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.shape.ListPayloads
import dk.bjarkebjarke.tally.data.shape.toFirestore
import dk.bjarkebjarke.tally.domain.household.REMOVE_UNSHARE_PAGE
import kotlinx.coroutines.tasks.await

/**
 * The list part of Remove member's end (PLAN 3.1 Remove member, M2-23), by the owner of [householdId], for the removed
 * [target]: `sharedWith = null` on the lists of [target] shared with the household, listed from the server
 * (`sharedWith` and `createdBy` equality filters) and written in plain batches of up to [REMOVE_UNSHARE_PAGE]; then the
 * marker's delete. A denied list or write (the person is a member again, or the household is deleted: the rules'
 * `unsharesRemoved`) deletes the marker instead of retrying. Another failure leaves the marker, which the owner's next
 * start resumes; the pages already sent stay unshared, and a run again unshares the rest. True when the marker is gone
 * or was never there.
 */
internal suspend fun finishRemoval(
    db: FirebaseFirestore,
    householdId: String,
    target: String,
): Boolean =
    try {
        try {
            unshareRemovedMembersLists(db, householdId, target)
        } catch (denied: FirebaseFirestoreException) {
            if (denied.code != PERMISSION_DENIED) throw denied
        }
        started { db.document("$HOUSEHOLDS/$householdId/$REMOVED/$target").delete() }.await()
        true
    } catch (expected: FirebaseFirestoreException) {
        false
    }

private suspend fun unshareRemovedMembersLists(
    db: FirebaseFirestore,
    householdId: String,
    target: String,
) {
    val listed =
        started {
            db
                .collection("lists")
                .whereEqualTo("sharedWith", householdId)
                .whereEqualTo("createdBy", target)
                .get(Source.SERVER)
        }.await()
    for (page in listed.documents.chunked(REMOVE_UNSHARE_PAGE)) {
        started {
            db
                .batch()
                .apply { page.forEach { update(it.reference, ListPayloads.sharedWith(null).toFirestore()) } }
                .commit()
        }.await()
    }
}
