package dk.bjarkebjarke.tally.data.list

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code.NOT_FOUND
import com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.household.started
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.data.shape.ItemPayloads
import dk.bjarkebjarke.tally.data.shape.toFirestore
import dk.bjarkebjarke.tally.domain.list.Anonymise
import dk.bjarkebjarke.tally.domain.list.FormerMembers
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.TallyList
import kotlinx.coroutines.tasks.await

/**
 * The lazy anonymise of former members over Firestore (M2-25; M2.md L6, Q1 A; PLAN 3.1 Items, 3.2), which the open
 * list runs on its first snapshots from the server ([FirestoreItems.open], M2-25.2). It nulls the uids [FormerMembers]
 * names, with the household's members read from the server, never from the phone's copy (a cached member set can miss
 * a person who rejoined, or hold one who left), and the caller's own uid always counted as current. When no uid is
 * anyone's but the list's creator's and the caller's, there is no member read (PLAN 3.3). Each page of
 * [FormerMembers.PAGE] items is one batch of `update()`s, each naming only the keys it nulls, so `updatedAt` stays and
 * an edit is never undone. An `updatedBy` the phone's copy holds as the caller's when its page is sent (their own
 * edit after the read, sent or not) is left as it is: nulling it would be allowed, as the caller's own.
 *
 * A whole page fails when an item changed in between (another member edited it, so the rules deny it; or someone
 * deleted it: its `update()` finds no document, NOT_FOUND, or the rules see none and deny it) or a person rejoined.
 * That failure is benign (no SYNC-02 message, the page held nothing the user wrote): the list doc, the page's items
 * and their former uids' member docs are read again in one transaction ([reread]), and the pass goes on with the items
 * not sent yet, till [PASSES] pages in a row failed so (PLAN 3.2). Any other failure (offline, signed out, the instance
 * a sign-out terminated), or a read again that finds the list gone, being deleted, shared otherwise or read-only for
 * this version (LIST-01.8), ends it: the next open tries again. A page sent when the connection drops stays in the
 * write queue and its wait suspends till the server answers; cancelling the caller leaves it queued, and the rules
 * check it when it is sent, so the caller must not wait on this call.
 *
 * It goes on after the list is left (M2-385, [FormerMemberPasses]), and nothing waits for more of it than the page on
 * its way. A sign-out ends it, and it never goes on as the next user: it keeps to the instance it began on, and sends
 * no page once another user is signed in. A list deleted meanwhile, or one I lost access to, denies the next page, and
 * the read again ends it. When my own list stops being shared, the rules let the rest through. Left, the list has no
 * listener, so the copy does not hold my edit on another phone, whose `updatedBy` a page may then null; nothing shows
 * it.
 *
 * [beforeRead] (with the path) and [beforePage] (with the page's item ids) run before each server read and each page:
 * the tests' hooks.
 */
internal class FirestoreFormerMembers(
    private val session: FirestoreSession,
    private val auth: FirebaseAuth,
    private val beforeRead: suspend (path: String) -> Unit = {},
    private val beforePage: suspend (itemIds: List<String>) -> Unit = {},
) {
    /** Nulls the former members' uids on [items] of [list], both as the phone read them from the server by [db]. */
    suspend fun anonymise(
        list: TallyList,
        items: List<ListItem>,
        db: FirebaseFirestore = session.firestore(),
    ) {
        val uid = auth.currentUser?.uid ?: return
        var pass = current(db, uid, list, items)?.let { Pass(db, list, items, it) }
        var passes = 0
        while (pass != null) {
            val sent: Pass = pass
            val failed = send(uid, sent)
            if (failed != null && failed.first.size < sent.items.size) passes = 0 // a page landed (M2-385)
            pass =
                failed?.takeIf { ++passes < PASSES }?.let { (left, denied) ->
                    reread(Pass(db, sent.list, left, sent.current), denied)
                }
        }
    }

    /** The instance, the list, the items not sent yet and the current uids a pass runs on. */
    private class Pass(
        val db: FirebaseFirestore,
        val list: TallyList,
        val items: List<ListItem>,
        val current: Set<String>,
    )

    /**
     * [pass]'s pages; on a benign failure (above) the items not sent yet, and the page that failed, else null: sent,
     * or ended otherwise.
     */
    private suspend fun send(
        uid: String,
        pass: Pass,
    ): Pair<List<ListItem>, List<String>>? {
        var left = pass.items
        for (page in FormerMembers.pages(pass.list, pass.current, pass.items)) {
            val ids = page.map(Anonymise::itemId)
            beforePage(ids)
            try {
                unedited(pass, uid, page).takeIf { it.isNotEmpty() }?.let { commit(uid, pass, it) }
            } catch (expected: FirebaseFirestoreException) {
                return (left to ids).takeIf { expected.code == PERMISSION_DENIED || expected.code == NOT_FOUND }
            }
            left = left.filterNot { it.id in ids }
        }
        return null
    }

    /**
     * The caller's uid and, when [FormerMembers.needsMembers], the members' from the server; null when that read
     * fails. When they are not needed (a private list, or no uid but the creator's and the caller's) the caller alone
     * stands for them, with no member read.
     */
    private suspend fun current(
        db: FirebaseFirestore,
        uid: String,
        list: TallyList,
        items: List<ListItem>,
    ): Set<String>? {
        val household = list.sharedWith
        return if (household != null && FormerMembers.needsMembers(list, uid, items)) {
            members(db, household)?.plus(uid)
        } else {
            setOf(uid)
        }
    }

    /** The uids with a member doc in [householdId], from the server; null when the read fails. */
    private suspend fun members(
        db: FirebaseFirestore,
        householdId: String,
    ): Set<String>? {
        val path = "households/$householdId/members".also { beforeRead(it) }
        return try {
            started { db.collection(path).get(Source.SERVER) }.await().map { it.id }.toSet()
        } catch (expected: FirebaseFirestoreException) {
            null
        }
    }

    /**
     * [pass] (its items not sent yet) again after its page of [denied] items failed: the list doc, those items and the
     * member docs of their former uids, read in one transaction, which goes to the server. A `get()` would not: the
     * open list's own listeners answer it with their view, which can lag the change behind the denial (R2-01). A
     * rejoined uid joins the current ones; an item gone drops out. Null when the read fails, or the list is gone, being
     * deleted or shared otherwise.
     */
    private suspend fun reread(
        pass: Pass,
        denied: List<String>,
    ): Pass? {
        val list = pass.list
        val household = list.sharedWith
        val uids =
            pass.items
                .filter { it.id in denied }
                .flatMap { listOfNotNull(it.createdBy, it.updatedBy) }
                .filter { FormerMembers.isFormer(it, list, pass.current) }
                .distinct()
                .takeIf { household != null }
                .orEmpty()
        val items = denied.map { "lists/${list.id}/items/$it" }
        val members = uids.map { "households/$household/members/$it" }
        val paths = listOf("lists/${list.id}") + items + members
        paths.forEach { beforeRead(it) }
        return try {
            val db = pass.db
            val docs = started { db.runTransaction { tx -> paths.map { tx.get(db.document(it)) } } }.await()
            val read = docs[0].takeIf { it.exists() }?.let(ListDocs::toList)?.takeUnless(TallyList::deleting)
            val fresh = docs.subList(1, 1 + items.size).filter { it.exists() }.associateBy { it.id }
            val rejoined = uids.filterIndexed { i, _ -> docs[1 + items.size + i].exists() }
            read?.takeIf { it.sharedWith == household }?.let { again ->
                val left = pass.items.mapNotNull { if (it.id in denied) fresh[it.id]?.let(::item) else it }
                Pass(db, again, left, pass.current + rejoined)
            }
        } catch (expected: FirebaseFirestoreException) {
            null
        }
    }

    /** [page] without an `updatedBy` that the copy holds as [uid]'s (above), and without an update left empty. */
    private suspend fun unedited(
        pass: Pass,
        uid: String,
        page: List<Anonymise>,
    ): List<Anonymise> =
        page.mapNotNull { update ->
            val own =
                update.updatedBy && cachedUpdatedBy(pass.db, "lists/${pass.list.id}/items/${update.itemId}") == uid
            if (own) update.copy(updatedBy = false).takeIf { it.createdBy } else update
        }

    /** The `updatedBy` of the copy's item at [path]; null when the copy does not hold it (the rules decide). */
    private suspend fun cachedUpdatedBy(
        db: FirebaseFirestore,
        path: String,
    ): String? =
        try {
            started { db.document(path).get(Source.CACHE) }.await().getString("updatedBy")
        } catch (expected: FirebaseFirestoreException) {
            null
        }

    /**
     * [page] as one batch of `update()`s, each setting only its nulled keys to null; awaited. Once [uid] is signed out
     * nothing is sent, and it fails as on the instance a sign-out terminated.
     */
    private suspend fun commit(
        uid: String,
        pass: Pass,
        page: List<Anonymise>,
    ) {
        started {
            check(session.current(auth, uid, pass.db)) { "signed out" }
            val batch = pass.db.batch()
            page.forEach { update ->
                batch.update(
                    pass.db.document("lists/${pass.list.id}/items/${update.itemId}"),
                    ItemPayloads.anonymised(update.createdBy, update.updatedBy).toFirestore(),
                )
            }
            batch.commit()
        }.await()
    }

    private companion object {
        /** The benign failures, with no page that landed between them, that end it; each but the last is read again. */
        const val PASSES = 3
    }
}
