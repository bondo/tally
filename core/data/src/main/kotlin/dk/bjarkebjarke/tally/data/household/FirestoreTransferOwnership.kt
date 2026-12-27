package dk.bjarkebjarke.tally.data.household

import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.data.shape.HouseholdPayloads
import dk.bjarkebjarke.tally.data.shape.toFirestore
import dk.bjarkebjarke.tally.domain.household.HouseholdNameStore
import dk.bjarkebjarke.tally.domain.household.Transfer
import dk.bjarkebjarke.tally.domain.household.transferRefusal
import dk.bjarkebjarke.tally.domain.household.writeTries
import kotlinx.coroutines.tasks.await

/**
 * Transfer ownership (PLAN 3.1, M1-31.4) over Firestore, for [FirestoreHouseholds], on [session]'s instance: as the
 * owner of the live household, read from the server, to a member whose member doc the owner reads from the server; one
 * batch updates `ownerUid`, empties `createdBy` and updates both member docs' `role`.
 */
internal class FirestoreTransferOwnership(
    private val session: FirestoreSession,
    private val names: HouseholdNameStore,
) {
    /**
     * [householdId] handed by its owner [uid] to [newOwner], in [writeTries]: a denied batch (the household or the new
     * owner changed meanwhile: transferred, deleted, or the new owner removed or gone) re-reads both and tries again.
     */
    suspend fun transfer(
        uid: String,
        householdId: String,
        newOwner: String,
    ): Transfer = writeTries(Transfer.Failed) { transferOnce(uid, householdId, newOwner) }

    /**
     * One try, as [transferRefusal] allows it, to a new owner whose member doc the owner reads from the server (one
     * that is gone, having left or been removed, is not a member to hand it to); null when a read or the batch was
     * denied.
     */
    private suspend fun transferOnce(
        uid: String,
        householdId: String,
        newOwner: String,
    ): Transfer? =
        transferRefusal(householdForWrite(session, names, householdId), uid, newOwner) ?: try {
            val db = session.firestore()
            val member = started { db.document(memberPath(householdId, newOwner)).get(Source.SERVER) }.await()
            if (member.exists()) transferBatch(db, uid, householdId, newOwner) else Transfer.NotTransferable
        } catch (expected: FirebaseFirestoreException) {
            if (expected.code == PERMISSION_DENIED) null else Transfer.Failed
        }

    /**
     * One batch (PLAN 3.1 Transfer ownership), which the rules allow only whole: `ownerUid` set to [newOwner] and
     * `createdBy` to null, the owner [uid]'s role member and the new owner's role owner. `ownerUid` is the source of
     * truth, the roles its copy.
     */
    private suspend fun transferBatch(
        db: FirebaseFirestore,
        uid: String,
        householdId: String,
        newOwner: String,
    ): Transfer {
        started {
            db
                .batch()
                .update(db.document("$HOUSEHOLDS/$householdId"), HouseholdPayloads.handOver(newOwner).toFirestore())
                .update(db.document(memberPath(householdId, uid)), HouseholdPayloads.role("member").toFirestore())
                .update(db.document(memberPath(householdId, newOwner)), HouseholdPayloads.role("owner").toFirestore())
                .commit()
        }.await()
        return Transfer.Transferred
    }
}
