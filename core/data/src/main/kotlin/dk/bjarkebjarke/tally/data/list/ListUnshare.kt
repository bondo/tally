package dk.bjarkebjarke.tally.data.list

import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.household.started
import dk.bjarkebjarke.tally.data.shape.ListPayloads
import dk.bjarkebjarke.tally.data.shape.toFirestore
import dk.bjarkebjarke.tally.domain.household.UNSHARE_PAGE
import dk.bjarkebjarke.tally.domain.household.writeTries
import kotlinx.coroutines.tasks.await

/**
 * Update list shape 2 by the creator (PLAN 3.1): `sharedWith = null` and `updatedAt` on every list [uid] created that
 * is shared with [householdId], listed from the server (`createdBy` and `sharedWith` equality filters, M2.md L11) and
 * written in plain batches of up to [UNSHARE_PAGE]: the Leave's and the self-heal's first step (PLAN 3.1 Leave,
 * users/{uid} self-heal order). Offline the list fails at once, so nothing is queued. A page queued when the connection
 * drops lands later, and an unshare again changes nothing, but nothing orders it before the self-heal's transactional
 * writes (P6, the clear), which go outside the write queue. Throws the first failure; the pages already sent stay
 * unshared, and a run again lists and unshares the rest.
 */
internal suspend fun unshareListsOf(
    db: FirebaseFirestore,
    uid: String,
    householdId: String,
) {
    val listed =
        started {
            db
                .collection("lists")
                .whereEqualTo("createdBy", uid)
                .whereEqualTo("sharedWith", householdId)
                .get(Source.SERVER)
        }.await()
    for (page in listed.documents.chunked(UNSHARE_PAGE)) {
        started {
            db
                .batch()
                .apply { page.forEach { update(it.reference, ListPayloads.sharedWith(null).toFirestore()) } }
                .commit()
        }.await()
    }
}

/**
 * M2-147: [unshareListsOf] again after the Leave batch. Until it landed the leaver [uid] was a member of [householdId],
 * so their other phone could share a list after the first unshare; now the rules deny it. In [writeTries], as a list
 * deleted after the query denies its whole page. Best effort: nothing resumes it, so a list left shared stays so until
 * its creator stops sharing it. As the batch, a page sent while the connection drops is waited for.
 */
internal suspend fun unshareLateShares(
    db: FirebaseFirestore,
    uid: String,
    householdId: String,
) = writeTries(Unit) {
    try {
        unshareListsOf(db, uid, householdId)
    } catch (expected: FirebaseFirestoreException) {
        if (expected.code == PERMISSION_DENIED) null else Unit
    }
}
