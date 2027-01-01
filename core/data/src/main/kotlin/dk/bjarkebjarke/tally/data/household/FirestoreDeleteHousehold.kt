package dk.bjarkebjarke.tally.data.household

import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.list.cacheUnshared
import dk.bjarkebjarke.tally.data.list.unshareListsInTries
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.data.session.startedWithRoom
import dk.bjarkebjarke.tally.data.shape.HouseholdPayloads
import dk.bjarkebjarke.tally.data.shape.UserPayloads
import dk.bjarkebjarke.tally.data.shape.toFirestore
import dk.bjarkebjarke.tally.domain.household.Deletion
import dk.bjarkebjarke.tally.domain.household.HouseholdNameStore
import dk.bjarkebjarke.tally.domain.household.INVITE_PAGE
import dk.bjarkebjarke.tally.domain.household.deletionRefusal
import dk.bjarkebjarke.tally.domain.household.writeTries
import kotlinx.coroutines.tasks.await

/**
 * Delete household (PLAN 3.1, M1-31.5) over Firestore, for [FirestoreHouseholds], on [session]'s instance: as the owner
 * of the live household, read from the server, the soft delete; then the cleanup ([cleanUpTombstone]), the owner's
 * clear of `householdId` and the household-name copy's deletion.
 */
internal class FirestoreDeleteHousehold(
    private val session: FirestoreSession,
    private val names: HouseholdNameStore,
) {
    /**
     * [householdId] deleted by its owner [uid], in [writeTries]: a denied soft delete (a transfer meanwhile) re-reads
     * the household and tries again. Once it is a tombstone, the cleanup, the unshare of the owner's own lists shared
     * with it and the clear; then the copy goes. One that failed (or a process that ended first) is resumed when the
     * app next comes to the front or starts (SelfHealStep.cleanUpIn), so it still ends Deleted.
     */
    suspend fun delete(
        uid: String,
        householdId: String,
    ): Deletion {
        val outcome = writeTries(Deletion.Failed) { softDeleteOnce(uid, householdId) }
        if (outcome == Deletion.Deleted && cleanedUpAndCleared(uid, householdId)) {
            names.delete() // before the last read, as the user can be in a new household from the clear on
            cacheUnshared(session.firestore(), uid, householdId)
        }
        return outcome
    }

    /**
     * One try, as [deletionRefusal] allows it: one update sets `deleted`, clears the name (#205) and nulls `createdBy`
     * (Q1 A, M2-16), nothing else (PLAN 3.1 Delete household), so the tombstone keeps no uid but `ownerUid`; null
     * when it was denied, to be tried again.
     */
    private suspend fun softDeleteOnce(
        uid: String,
        householdId: String,
    ): Deletion? =
        deletionRefusal(householdForWrite(session, names, householdId), uid) ?: try {
            val db = session.firestore()
            started {
                db
                    .document(
                        "$HOUSEHOLDS/$householdId",
                    ).update(HouseholdPayloads.tombstone().toFirestore())
            }.await()
            Deletion.Deleted
        } catch (expected: FirebaseFirestoreException) {
            if (expected.code == PERMISSION_DENIED) null else Deletion.Failed
        }

    /**
     * The cleanup, then the unshare of the owner's own lists ([unshareListsInTries], PLAN 3.1 Delete household), then
     * the owner's clear, which the rules allow once their own member doc is gone (M1-08); false when one failed. The
     * last two are never queued ([sendIfStillMeant]): the owner can do them on another device and share the lists anew.
     * They skip the phone's copy, so what they changed is read again after them ([cacheUnshared] in [delete]).
     */
    private suspend fun cleanedUpAndCleared(
        uid: String,
        householdId: String,
    ): Boolean =
        try {
            val db = session.firestore()
            session.cleanUpTombstone(db, householdId)
            unshareListsInTries(db, uid, householdId)
            val user = db.document("users/$uid")
            sendIfStillMeant(db, inNoOtherHousehold(uid, householdId)) {
                it.update(user, UserPayloads.userHousehold(null).toFirestore())
            }
            cacheFromServer(user)
            true
        } catch (expected: FirebaseFirestoreException) {
            false
        }
}

/**
 * The owner's cleanup of the tombstone [householdId] (PLAN 3.1 Delete household), each listed from the server and
 * deleted in pages: its invites (the query on `householdId` alone, which the cleanup rule allows), then its removed
 * markers, then its members, the owner's own included. Nothing new can be written under a tombstone, so one pass
 * empties it. Throws the first failure; the pages already deleted stay deleted, and a run again deletes the rest.
 */
internal suspend fun FirestoreSession.cleanUpTombstone(
    db: FirebaseFirestore,
    householdId: String,
) {
    deletePaged(db) { db.collection(INVITES).whereEqualTo(HOUSEHOLD_ID, householdId) }
    deletePaged(db) { db.collection("$HOUSEHOLDS/$householdId/$REMOVED") }
    deletePaged(db) { db.collection("$HOUSEHOLDS/$householdId/members") }
}

/**
 * The docs of [query] listed from the server and deleted in plain batches of up to [INVITE_PAGE] (ADR 0002 (e)): a
 * delete queued when the connection drops lands later and deletes what is already gone. With too little free space
 * on the phone the next page is not sent ([startedWithRoom]).
 */
internal suspend fun FirestoreSession.deletePaged(
    db: FirebaseFirestore,
    query: () -> Query,
) {
    val listed = started { query().get(Source.SERVER) }.await()
    for (page in listed.documents.chunked(INVITE_PAGE)) {
        startedWithRoom { db.batch().apply { page.forEach { delete(it.reference) } }.commit() }.await()
    }
}
