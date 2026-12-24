package dk.bjarkebjarke.tally.data.list

import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED
import com.google.firebase.firestore.QuerySnapshot
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.household.StillMeant
import dk.bjarkebjarke.tally.data.household.cacheFromServer
import dk.bjarkebjarke.tally.data.household.inNoOtherHousehold
import dk.bjarkebjarke.tally.data.household.sendIfStillMeant
import dk.bjarkebjarke.tally.data.household.started
import dk.bjarkebjarke.tally.data.shape.ListPayloads
import dk.bjarkebjarke.tally.data.shape.toFirestore
import dk.bjarkebjarke.tally.domain.household.UNSHARE_PAGE
import dk.bjarkebjarke.tally.domain.household.triesUntilAllowed
import kotlinx.coroutines.tasks.await

/**
 * [unshareListsOf] [inTries]: the unshare of the self-heal, of an account deletion and of Delete household, and the
 * Leave's last. What stays, for a removed user's self-heal ([inNoOtherHousehold]): a rejoin and a share before a page's
 * own read, in the moment since the self-heal's own read (M2-156), which a denied page makes longer by its new tries.
 */
internal suspend fun unshareListsInTries(
    db: FirebaseFirestore,
    uid: String,
    householdId: String,
    meant: StillMeant = inNoOtherHousehold(uid, householdId),
) = inTries { unshareListsOf(db, uid, householdId, meant) }

/**
 * [unshare], which lists and sends its pages, again when one is denied, in [triesUntilAllowed] (M2-173.1, #873): a
 * list flagged and deleted after the query, by this phone or another, needs no unshare but denies its whole page.
 * Throws the last try's denial, and any other failure at once; the next start unshares the rest, except after a Leave
 * ([unshareLateShares]).
 */
private suspend fun inTries(unshare: suspend () -> Unit) {
    val lastDenial =
        triesUntilAllowed {
            try {
                unshare()
                null
            } catch (denied: FirebaseFirestoreException) {
                if (denied.code == PERMISSION_DENIED) denied else throw denied
            }
        }
    if (lastDenial != null) throw lastDenial
}

/**
 * Update list shape 2 by the creator (PLAN 3.1): `sharedWith = null` and `updatedAt` on every list [uid] created that
 * is shared with [householdId], listed from the server (`createdBy` and `sharedWith` equality filters, M2.md L11) and
 * written in pages of up to [UNSHARE_PAGE], one after the other, each only while it is [meant] and never queued
 * ([sendIfStillMeant]). The next writes (the Leave's, P6, the clear) are sent once the last page was answered, so their
 * order holds. Throws the first failure; the pages already sent stay unshared, a run again unshares the rest. A list
 * deleted after the query denies its whole page: the Leave's own tries run this again, the others use [inTries]. A list
 * the server holds as `deleting` is left out: the start's list delete can delete several of them one after the other,
 * and each could deny one of the tries ([inTries]). It stays shared until its delete ends, which its creator's next
 * start finishes too. A flag only queued on this phone does not count (a server query shows it): it can still be lost.
 */
internal suspend fun unshareListsOf(
    db: FirebaseFirestore,
    uid: String,
    householdId: String,
    meant: StillMeant,
) {
    val listed = listsSharedWith(db, creator = uid, householdId)
    val kept =
        listed.documents.filter { it.getBoolean(ListDeletePass.DELETING) != true || it.metadata.hasPendingWrites() }
    for (page in kept.map { it.reference }.chunked(UNSHARE_PAGE)) {
        sendIfStillMeant(db, meant) { transaction ->
            page.forEach { transaction.update(it, ListPayloads.sharedWith(null).toFirestore()) }
        }
    }
}

/**
 * The lists [creator] created that are shared with [householdId], listed from the server, for [unshareListsOf],
 * [cacheUnshared] and Remove member's end (`finishRemoval`). Only the query is shared (M2-214.1), as the writes differ:
 * Remove member's are plain batches of its own page size, and take the lists flagged `deleting` too.
 */
internal suspend fun listsSharedWith(
    db: FirebaseFirestore,
    creator: String,
    householdId: String,
): QuerySnapshot =
    started {
        db
            .collection("lists")
            .whereEqualTo("createdBy", creator)
            .whereEqualTo("sharedWith", householdId)
            .get(Source.SERVER)
    }.await()

/**
 * The lists [unshareListsInTries] made private, read again into the phone's own copy, which a transaction skips: a
 * server query that no longer finds them there makes Firestore look each of them up. Best effort, as [cacheFromServer].
 */
internal suspend fun cacheUnshared(
    db: FirebaseFirestore,
    uid: String,
    householdId: String,
) {
    try {
        listsSharedWith(db, creator = uid, householdId)
    } catch (expected: FirebaseFirestoreException) {
        // unshared; the overview's listener brings the copy up to date once the server answers
    }
}

/**
 * M2-147: [unshareListsInTries] after the Leave batch. Until it landed the leaver [uid] was a member of [householdId],
 * so their other phone could share a list after the first unshare; now the rules deny it. Best effort: nothing resumes
 * it, so a list left shared stays so until its creator stops sharing it.
 */
internal suspend fun unshareLateShares(
    db: FirebaseFirestore,
    uid: String,
    householdId: String,
    meant: StillMeant,
) {
    try {
        unshareListsInTries(db, uid, householdId, meant)
    } catch (expected: FirebaseFirestoreException) {
        // still shared: the caller's Leave stands
    }
}
