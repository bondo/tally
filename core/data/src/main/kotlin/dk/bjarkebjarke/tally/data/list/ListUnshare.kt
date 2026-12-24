package dk.bjarkebjarke.tally.data.list

import com.google.android.gms.tasks.Task
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code.ABORTED
import com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.household.ONE_ATTEMPT
import dk.bjarkebjarke.tally.data.household.started
import dk.bjarkebjarke.tally.data.shape.ListPayloads
import dk.bjarkebjarke.tally.data.shape.toFirestore
import dk.bjarkebjarke.tally.domain.household.UNSHARE_PAGE
import dk.bjarkebjarke.tally.domain.household.writeTries
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.tasks.await

/**
 * Update list shape 2 by the creator (PLAN 3.1): `sharedWith = null` and `updatedAt` on every list [uid] created that
 * is shared with [householdId], listed from the server (`createdBy` and `sharedWith` equality filters, M2.md L11) and
 * written in plain batches of up to [UNSHARE_PAGE]: the first step of the Leave, its last ([unshareLateShares]) and the
 * owner's after Delete household (PLAN 3.1). Offline the list fails at once, so nothing is queued. A page queued when
 * the connection drops lands later, also after the process ended (M2-156.1.1). While the process lives its caller waits
 * for it, so the Leave batch and the clear come after it. The self-heal gives up waiting, so it uses
 * [unshareListsUnqueued]. Throws the first failure; the pages already sent stay unshared, and a run again lists and
 * unshares the rest.
 */
internal suspend fun unshareListsOf(
    db: FirebaseFirestore,
    uid: String,
    householdId: String,
) = unsharePages(db, uid, householdId) { page ->
    db
        .batch()
        .apply { page.forEach { update(it, ListPayloads.sharedWith(null).toFirestore()) } }
        .commit()
}

/**
 * [unshareListsOf] for the self-heal and an account deletion's (M2-156.1), each page a transaction with [ONE_ATTEMPT],
 * which goes outside the write queue: a page the connection drops on fails, and does not wait on the phone for the next
 * connection, when the user can have rejoined and shared the lists again on another device. A page can still be on its
 * way when the self-heal gives up, for up to about a minute on a connection that hangs. So it reads `users/{uid}`
 * first: a rejoin after that read changes the doc, and the server then refuses the page. An answer to that read that
 * comes after the self-heal gave up can be of after the rejoin, so nothing is sent then. What stays is a rejoin and a
 * share before that read, in the moment since the self-heal's own read (M2-156). The next writes (the own invites, P6,
 * the clear) are sent once the last page was answered, so their order holds.
 */
internal suspend fun unshareListsUnqueued(
    db: FirebaseFirestore,
    uid: String,
    householdId: String,
) {
    val caller = currentCoroutineContext().job
    unsharePages(db, uid, householdId) { page ->
        val user = db.document("users/$uid")
        db.runTransaction(ONE_ATTEMPT) { transaction ->
            transaction.get(user)
            if (!caller.isActive) throw FirebaseFirestoreException("given up", ABORTED)
            page.forEach { transaction.update(it, ListPayloads.sharedWith(null).toFirestore()) }
        }
    }
}

/** The lists of [unshareListsOf] listed, then [send] for each page of up to [UNSHARE_PAGE], one after the other. */
private suspend fun unsharePages(
    db: FirebaseFirestore,
    uid: String,
    householdId: String,
    send: (List<DocumentReference>) -> Task<*>,
) {
    val listed =
        started {
            db
                .collection("lists")
                .whereEqualTo("createdBy", uid)
                .whereEqualTo("sharedWith", householdId)
                .get(Source.SERVER)
        }.await()
    for (page in listed.documents.map { it.reference }.chunked(UNSHARE_PAGE)) started { send(page) }.await()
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
