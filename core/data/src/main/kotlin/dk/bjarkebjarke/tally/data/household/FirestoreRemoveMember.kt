package dk.bjarkebjarke.tally.data.household

import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.data.session.needRoom
import dk.bjarkebjarke.tally.data.session.noRoom
import dk.bjarkebjarke.tally.data.session.startedWithRoom
import dk.bjarkebjarke.tally.data.shape.HouseholdPayloads
import dk.bjarkebjarke.tally.data.shape.toFirestore
import dk.bjarkebjarke.tally.domain.household.HouseholdNameStore
import dk.bjarkebjarke.tally.domain.household.HouseholdState
import dk.bjarkebjarke.tally.domain.household.REMOVE_BATCH_INVITES
import dk.bjarkebjarke.tally.domain.household.Removal
import dk.bjarkebjarke.tally.domain.household.inviteDeletes
import dk.bjarkebjarke.tally.domain.household.removalRefusal
import dk.bjarkebjarke.tally.domain.household.writeTries
import kotlinx.coroutines.tasks.await

/**
 * Remove member (PLAN 3.1, M1-31.3) over Firestore, for [FirestoreHouseholds], on [session]'s instance: as the owner of
 * the live household, read from the server, of a target whose member doc is there; the target's invites beyond
 * [REMOVE_BATCH_INVITES] deleted first in pages, then one batch, then the lists' unshare and the marker's delete.
 */
internal class FirestoreRemoveMember(
    private val session: FirestoreSession,
    private val names: HouseholdNameStore,
) {
    /**
     * [target] removed from [householdId] by its owner [uid], in [writeTries]: a denied write re-reads the household,
     * the target and the invites, and tries again. Once removed, the owner sets `sharedWith = null` on the
     * target's lists shared with the household ([finishRemoval], M2-23), then deletes the marker. A marker whose delete
     * failed (or a process that ended first) is deleted at the owner's next start (SelfHealStep.deleteMarkersIn), so it
     * still ends Removed.
     */
    suspend fun remove(
        uid: String,
        householdId: String,
        target: String,
    ): Removal {
        val outcome = writeTries(Removal.Failed) { removeOnce(uid, householdId, target) }
        // A failed unshare or marker delete (or a process that ended first) is left for the owner's next start.
        if (outcome == Removal.Removed) session.finishRemoval(householdId, target)
        return outcome
    }

    /**
     * One try, as [removalRefusal] allows it, of a target whose member doc the owner reads from the server (one that is
     * gone, having left meanwhile, is not removable); null when a read or write was denied, to be tried again.
     */
    private suspend fun removeOnce(
        uid: String,
        householdId: String,
        target: String,
    ): Removal? =
        removalRefusal(householdForWrite(session, names, householdId), uid, target) ?: try {
            val db = session.firestore()
            val member = started { db.document(memberPath(householdId, target)).get(Source.SERVER) }.await()
            if (member.exists()) removalBatch(db, householdId, target) else Removal.NotRemovable
        } catch (expected: FirebaseFirestoreException) {
            when {
                expected.noRoom -> Removal.NoRoom
                expected.code == PERMISSION_DENIED -> null
                else -> Removal.Failed
            }
        }

    /**
     * The target's invites to [householdId] (the owner's query narrowed to them), those beyond [REMOVE_BATCH_INVITES]
     * deleted first in pages, then one batch (ADR 0002 (e)): the marker `removed/{target}` with `removedAt` the
     * server's time (a create, or an overwrite of one a crash left), the target's member doc and the rest of the
     * invites, which the rules allow only together (PLAN 3.1 Remove member).
     */
    private suspend fun removalBatch(
        db: FirebaseFirestore,
        householdId: String,
        target: String,
    ): Removal {
        val inBatch = session.deleteInvitesBeyond(db, householdId, target, REMOVE_BATCH_INVITES)
        started {
            session.needRoom()
            db
                .batch()
                .set(db.document(marker(householdId, target)), HouseholdPayloads.removedMarker().toFirestore())
                .delete(db.document(memberPath(householdId, target)))
                .apply { inBatch.forEach { delete(db.document("$INVITES/$it")) } }
                .commit()
        }.await()
        return Removal.Removed
    }

    private fun marker(
        householdId: String,
        uid: String,
    ) = "$HOUSEHOLDS/$householdId/$REMOVED/$uid"
}

/** The path of [uid]'s member doc in [householdId]. */
internal fun memberPath(
    householdId: String,
    uid: String,
) = "$HOUSEHOLDS/$householdId/members/$uid"

/** The removed markers' subcollection under a household (PLAN 3.1 Remove member). */
internal const val REMOVED = "removed"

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
 * the codes left for the batch. Each page is looked at first ([startedWithRoom]).
 */
internal suspend fun FirestoreSession.deleteInvitesBeyond(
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
        startedWithRoom {
            db.batch().apply { page.forEach { delete(db.document("$INVITES/$it")) } }.commit()
        }.await()
    }
    return deletes.inBatch
}
