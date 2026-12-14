package dk.bjarkebjarke.tally.data.account

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code.NOT_FOUND
import com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.household.started
import dk.bjarkebjarke.tally.data.list.ListDeletePass
import dk.bjarkebjarke.tally.data.list.PassStep
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.list.ListDeletion
import kotlinx.coroutines.tasks.await

/**
 * The list calls of AUTH-04 (PLAN 3.1 Account deletion; M2-40), next to [FirebaseAccountDeletion] and on the session's
 * instance. Nothing calls them yet: M2-24 puts them in DeleteAccount's order (the anonymise before the leave, the own
 * lists' delete after it) and in AccountDeletion. Each is for the signed-in [uid] only, lists from the server first
 * (offline that fails at once and queues nothing), and is safe to run again after a process that ended anywhere in it
 * (P7): what is done is not found again. Each answers whether nothing is left for this caller to do, and throws nothing
 * but `CancellationException`. A page or flag sent as the connection drops stays queued and its wait suspends till the
 * server answers, as in Delete list. [beforePage] (with the list's and the page's item ids) runs before each anonymise
 * page and [afterStep] after each step of a list delete: the tests' hooks.
 */
class FirestoreAccountLists internal constructor(
    private val session: FirestoreSession,
    private val auth: FirebaseAuth,
    private val beforePage: suspend (listId: String, itemIds: List<String>) -> Unit,
    private val afterStep: suspend (PassStep) -> Unit,
) {
    /** The app's calls: on the default Firebase app's Auth. */
    constructor(session: FirestoreSession) : this(session, FirebaseAuth.getInstance(), { _, _ -> }, {})

    /**
     * The own-uid anonymise (M2.md L6, the anonymise rule of M2-12): on every list shared with [householdId] that
     * another person created, `createdBy` and `updatedBy` set to null where they are [uid] (one server query on each,
     * L11), in pages of [PAGE] items, each one batch of `update()`s naming only the keys it nulls, so `updatedAt`,
     * `have` and the counters stay. A list flagged `deleting` is not anonymised (the rules deny item updates there):
     * its delete is finished instead ([ListDeletePass]), which removes the items. A page that fails because an item
     * changed (denied) or went (NOT_FOUND) in between reads the list again from the server and queries again, [PASSES]
     * passes at most; a list that can no longer be read (gone, unshared) is done. A denied list query (the caller is no
     * longer a member) is done too: nothing is left that the caller may write, and the lazy anonymise of Q1 A (M2-25)
     * nulls the uid when a member opens the list. False when not signed in as [uid], offline, or a list is left
     * unfinished.
     */
    suspend fun anonymiseOwnItems(
        uid: String,
        householdId: String,
    ): Boolean {
        val shared =
            listed(uid, SHARED_WITH, householdId) { failure ->
                emptyList<DocumentSnapshot>().takeIf { failure.code == PERMISSION_DENIED }
            } ?: return false
        return shared.filter { it.getString(CREATED_BY) != uid }.all { list ->
            if (list.flagged()) finish(list.reference) else anonymiseOn(uid, list.reference)
        }
    }

    /**
     * The delete of every list [uid] created, private or shared, with every item on it, also the items others added
     * (AUTH-04.1): each list the server query `createdBy == uid` finds is flagged and deleted as Delete list does
     * (M2.md L4, [ListDeletePass]); one already flagged (a delete that ended after its flag) is not flagged again.
     * False when not signed in as [uid], offline, or a list's delete did not end [ListDeletion.Deleted].
     */
    suspend fun deleteOwnLists(uid: String): Boolean {
        val own = listed(uid, CREATED_BY, uid) { null } ?: return false
        return own.all { list -> if (list.flagged()) finish(list.reference) else delete(list.reference) }
    }

    /**
     * The lists with [field] == [value] from the server; null when not signed in as [uid], and on a failed query
     * whatever [failed] makes of it.
     */
    private suspend fun listed(
        uid: String,
        field: String,
        value: String,
        failed: (FirebaseFirestoreException) -> List<DocumentSnapshot>?,
    ): List<DocumentSnapshot>? {
        if (auth.currentUser?.uid != uid) return null
        return try {
            started {
                session
                    .firestore()
                    .collection(LISTS)
                    .whereEqualTo(field, value)
                    .get(Source.SERVER)
            }.await().documents
        } catch (e: FirebaseFirestoreException) {
            failed(e)
        }
    }

    /** Delete list's flag (Update list shape 4, queued), then its pass once the server holds the flag. */
    private suspend fun delete(list: DocumentReference): Boolean {
        val flag =
            try {
                list.update(mapOf(ListDeletePass.DELETING to true, UPDATED_AT to FieldValue.serverTimestamp()))
            } catch (expected: IllegalStateException) {
                return false // the instance a sign-out terminated
            }
        afterStep(PassStep.FLAG)
        return ListDeletePass(list, afterStep).run { flag.await() } == ListDeletion.Deleted
    }

    /**
     * The pass of a list someone flagged, once the server holds every write this phone queued: a `Source.SERVER`
     * read shows pending writes, so a flag of this phone's may not be on the server yet (PLAN 3.1 Delete list).
     */
    private suspend fun finish(list: DocumentReference): Boolean =
        ListDeletePass(list, afterStep).run { started { list.firestore.waitForPendingWrites() }.await() } ==
            ListDeletion.Deleted

    /** [anonymiseOwnItems] on [list], which was not flagged when it was listed. */
    private suspend fun anonymiseOn(
        uid: String,
        list: DocumentReference,
    ): Boolean {
        repeat(PASSES) {
            val ended = pass(uid, list)
            if (ended != null) return ended
        }
        return false
    }

    /** One pass on [list]: whether it ended done, or null to pass again after a page that failed (above). */
    private suspend fun pass(
        uid: String,
        list: DocumentReference,
    ): Boolean? =
        try {
            sendPages(uid, list)
            true
        } catch (e: FirebaseFirestoreException) {
            if (e.code == PERMISSION_DENIED || e.code == NOT_FOUND) afterFailedPage(list) else false
        }

    /**
     * [list] read again from the server: done when it is gone or the rules deny it (gone, or no longer readable); its
     * delete finished when it is flagged; null (pass again) when it is still there and not flagged.
     */
    private suspend fun afterFailedPage(list: DocumentReference): Boolean? =
        try {
            val again = started { list.get(Source.SERVER) }.await()
            when {
                !again.exists() -> true
                again.flagged() -> finish(list)
                else -> null
            }
        } catch (e: FirebaseFirestoreException) {
            e.code == PERMISSION_DENIED
        }

    /** The items of [list] that name [uid], from the server, nulled in pages; throws the first failure. */
    private suspend fun sendPages(
        uid: String,
        list: DocumentReference,
    ) {
        val named = mutableMapOf<DocumentReference, Set<String>>()
        for (field in listOf(CREATED_BY, UPDATED_BY)) {
            val found = started { list.collection(ITEMS).whereEqualTo(field, uid).get(Source.SERVER) }.await()
            found.documents.forEach { named[it.reference] = named[it.reference].orEmpty() + field }
        }
        for (page in named.entries.chunked(PAGE)) {
            beforePage(list.id, page.map { it.key.id })
            started {
                list.firestore
                    .batch()
                    .apply { page.forEach { (item, keys) -> update(item, keys.associateWith { null }) } }
                    .commit()
            }.await()
        }
    }

    internal companion object {
        /** Items per anonymise batch (M2.md L10, ADR 0002 (e)). */
        const val PAGE = 5

        /** The first pass and up to two more, each after a page that failed because an item changed or went. */
        const val PASSES = 3
        private const val LISTS = "lists"
        private const val ITEMS = "items"
        private const val CREATED_BY = "createdBy"
        private const val UPDATED_BY = "updatedBy"
        private const val SHARED_WITH = "sharedWith"
        private const val UPDATED_AT = "updatedAt"
    }
}

/** Whether the list doc is flagged `deleting` (M2.md L4). */
private fun DocumentSnapshot.flagged() = getBoolean(ListDeletePass.DELETING) == true
