package dk.bjarkebjarke.tally.data.household

import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.household.HouseholdNameStore
import dk.bjarkebjarke.tally.domain.household.HouseholdState
import dk.bjarkebjarke.tally.domain.household.Removal
import dk.bjarkebjarke.tally.domain.household.inviteDeletes
import kotlinx.coroutines.tasks.await

/** Remove member (PLAN 3.1, M1-31.3) over Firestore, for [FirestoreHouseholds], on [session]'s instance. */
internal class FirestoreRemoveMember(
    private val session: FirestoreSession,
    private val names: HouseholdNameStore,
) {
    /** [target] removed from [householdId] by its owner [uid]. */
    suspend fun remove(
        uid: String,
        householdId: String,
        target: String,
    ): Removal = TODO("M1-31.3: $uid $householdId $target $session $names")
}

/**
 * The household doc from the server before a Leave or a Remove member, its name saved in [names] while live (PLAN 3.1
 * HH-06 household name); a refused read (removed, or no member) is gone.
 */
internal suspend fun householdForWrite(
    session: FirestoreSession,
    names: HouseholdNameStore,
    householdId: String,
): HouseholdState =
    try {
        val doc = started { session.firestore().document("$HOUSEHOLDS/$householdId").get(Source.SERVER) }.await()
        names.remember(householdId, stateOf(doc))
    } catch (expected: FirebaseFirestoreException) {
        if (expected.code == PERMISSION_DENIED) HouseholdState.Gone else HouseholdState.Failed
    }

/**
 * [creator]'s invites to [householdId] from the server (a plain member's own query, or the owner's narrowed to one
 * creator; PLAN 3.1 Query invites), those beyond [batchLimit] deleted first in pages ([inviteDeletes], ADR 0002 (e)):
 * the codes left for the batch.
 */
internal suspend fun deleteInvitesBeyond(
    db: FirebaseFirestore,
    householdId: String,
    creator: String,
    batchLimit: Int,
): List<String> {
    val query =
        started {
            val household = db.collection(INVITES).whereEqualTo(HOUSEHOLD_ID, householdId)
            household.whereEqualTo(CREATED_BY, creator).get(Source.SERVER)
        }
    val deletes = inviteDeletes(query.await().documents.map { it.id }, batchLimit)
    for (page in deletes.pages) {
        started { db.batch().apply { page.forEach { delete(db.document("$INVITES/$it")) } }.commit() }.await()
    }
    return deletes.inBatch
}
