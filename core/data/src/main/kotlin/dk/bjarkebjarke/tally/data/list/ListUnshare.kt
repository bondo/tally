package dk.bjarkebjarke.tally.data.list

import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.household.started
import dk.bjarkebjarke.tally.data.shape.ListPayloads
import dk.bjarkebjarke.tally.data.shape.toFirestore
import dk.bjarkebjarke.tally.domain.household.UNSHARE_PAGE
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
