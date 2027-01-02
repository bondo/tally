package dk.bjarkebjarke.tally.data.household

import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED
import dk.bjarkebjarke.tally.data.list.listsSharedWith
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.data.session.startedWithRoom
import dk.bjarkebjarke.tally.data.session.transaction
import dk.bjarkebjarke.tally.data.shape.ListPayloads
import dk.bjarkebjarke.tally.data.shape.toFirestore
import dk.bjarkebjarke.tally.domain.household.REMOVE_UNSHARE_PAGE
import dk.bjarkebjarke.tally.domain.household.unshareEnds
import dk.bjarkebjarke.tally.domain.household.writeTries
import kotlinx.coroutines.tasks.await

/**
 * The list part of Remove member's end (PLAN 3.1 Remove member, M2-23), by the owner of [householdId], for the removed
 * [target]: `sharedWith = null` on the lists of [target] shared with the household, listed from the server
 * (`sharedWith` and `createdBy` equality filters) and written in plain batches of up to [REMOVE_UNSHARE_PAGE]; then the
 * marker's delete. A denied list or write deletes the marker instead when the person is a member again or the household
 * is deleted (the rules' `unsharesRemoved`, [unshareIsOver]). Denied for another reason, such as a list its creator
 * unshared or deleted after the query, which denies its whole page, it lists and sends again, in [writeTries] (M2-147).
 * Every try denied, or another failure, leaves the marker, which the owner's next start resumes; the pages already sent
 * stay unshared, and a run again unshares the rest; so does too little free space, looked at before each write
 * (M2-372.1.2). True when the marker is gone or was never there.
 */
internal suspend fun FirestoreSession.finishRemoval(
    householdId: String,
    target: String,
    db: FirebaseFirestore = firestore(),
): Boolean =
    try {
        val over =
            writeTries(false) {
                val done =
                    unlessDenied(false) {
                        unshareRemovedMembersLists(db, householdId, target)
                        true
                    }
                if (done || unlessDenied(true) { unshareIsOver(db, householdId, target) }) true else null
            }
        if (over) startedWithRoom { db.document("$HOUSEHOLDS/$householdId/$REMOVED/$target").delete() }.await()
        over
    } catch (expected: FirebaseFirestoreException) {
        false
    }

/** What [call] answers, or [denied] when the rules denied it; any other failure is thrown. */
private suspend fun unlessDenied(
    denied: Boolean,
    call: suspend () -> Boolean,
): Boolean =
    try {
        call()
    } catch (expected: FirebaseFirestoreException) {
        if (expected.code != PERMISSION_DENIED) throw expected
        denied
    }

/**
 * What a denied unshare says ([unshareEnds]), the household and [target]'s member doc read in one transaction, which
 * goes to the server: a `get()` is answered by an open screen's listener, which can lag (FirestoreHouseholdStart). The
 * read denied means a household the caller is no longer in, so nothing is left for them to unshare.
 */
private suspend fun unshareIsOver(
    db: FirebaseFirestore,
    householdId: String,
    target: String,
): Boolean {
    val (household, member) =
        started {
            val docs = db.document("$HOUSEHOLDS/$householdId") to db.document(memberPath(householdId, target))
            db.transaction { it.get(docs.first) to it.get(docs.second) }
        }.await()
    return unshareEnds(stateOf(household), member.exists())
}

private suspend fun FirestoreSession.unshareRemovedMembersLists(
    db: FirebaseFirestore,
    householdId: String,
    target: String,
) {
    val listed = listsSharedWith(db, creator = target, householdId)
    for (page in listed.documents.chunked(REMOVE_UNSHARE_PAGE)) {
        startedWithRoom {
            db
                .batch()
                .apply { page.forEach { update(it.reference, ListPayloads.sharedWith(null).toFirestore()) } }
                .commit()
        }.await()
    }
}
