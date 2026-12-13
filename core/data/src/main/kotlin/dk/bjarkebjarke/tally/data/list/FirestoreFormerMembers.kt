package dk.bjarkebjarke.tally.data.list

import com.google.android.gms.tasks.Task
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code.NOT_FOUND
import com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.household.started
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.list.Anonymise
import dk.bjarkebjarke.tally.domain.list.FormerMembers
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.TallyList
import kotlinx.coroutines.tasks.await

/**
 * The lazy anonymise of former members over Firestore (M2-25; M2.md L6, Q1 A; PLAN 3.1 Items, 3.2), which the open
 * list runs on its first snapshots from the server ([FirestoreItems.open], M2-25.1). It nulls the uids [FormerMembers]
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
 * not sent yet, [PASSES] passes at most (PLAN 3.2). Any other failure (offline, signed out, the instance a sign-out
 * terminated), or a read again that finds the list gone, being deleted or shared otherwise, ends it: the next open
 * tries again. A page sent when the connection
 * drops stays in the write queue and its wait suspends till the server answers; cancelling the caller leaves it queued,
 * and the rules check it when it is sent, so the caller must not wait on this call. [beforeRead] (with the path) and
 * [beforePage] (with the page's item ids) run before each server read and each page: the tests' hooks.
 */
internal class FirestoreFormerMembers(
    private val session: FirestoreSession,
    private val auth: FirebaseAuth,
    private val beforeRead: suspend (path: String) -> Unit = {},
    private val beforePage: suspend (itemIds: List<String>) -> Unit = {},
) {
    /** Nulls the former members' uids on [items] of [list], both as the phone read them from the server. */
    suspend fun anonymise(
        list: TallyList,
        items: List<ListItem>,
    ) {
        val uid = auth.currentUser?.uid ?: return
        var pass = current(uid, list, items)?.let { Pass(list, items, it) }
        var passes = 0
        while (pass != null) {
            val sent: Pass = pass
            val failed = send(uid, sent)?.takeIf { ++passes < PASSES }
            pass = failed?.let { (left, denied) -> reread(Pass(sent.list, left, sent.current), denied) }
        }
    }

    /** The list, the items not sent yet and the current uids a pass runs on. */
    private class Pass(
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
                unedited(pass.list.id, uid, page).takeIf { it.isNotEmpty() }?.let { commit(pass.list.id, it) }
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
        uid: String,
        list: TallyList,
        items: List<ListItem>,
    ): Set<String>? {
        val household = list.sharedWith
        return if (household != null && FormerMembers.needsMembers(list, uid, items)) {
            members(household)?.plus(uid)
        } else {
            setOf(uid)
        }
    }

    /** The uids with a member doc in [householdId], from the server; null when the read fails. */
    private suspend fun members(householdId: String): Set<String>? =
        try {
            server("households/$householdId/members") { collection(it).get(Source.SERVER) }
                .documents
                .map { it.id }
                .toSet()
        } catch (expected: FirebaseFirestoreException) {
            null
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
            val db = session.firestore()
            val docs = started { db.runTransaction { tx -> paths.map { tx.get(db.document(it)) } } }.await()
            val read = docs[0].takeIf { it.exists() }?.let(ListDocs::toList)?.takeUnless(TallyList::deleting)
            val fresh = docs.subList(1, 1 + items.size).filter { it.exists() }.associateBy { it.id }
            val rejoined = uids.filterIndexed { i, _ -> docs[1 + items.size + i].exists() }
            read?.takeIf { it.sharedWith == household }?.let {
                val left =
                    pass.items.mapNotNull { item ->
                        if (item.id in
                            denied
                        ) {
                            fresh[item.id]?.let(::item)
                        } else {
                            item
                        }
                    }
                Pass(it, left, pass.current + rejoined)
            }
        } catch (expected: FirebaseFirestoreException) {
            null
        }
    }

    /** [read] of [path] from the server, after [beforeRead]; awaited. */
    private suspend fun <T> server(
        path: String,
        read: FirebaseFirestore.(String) -> Task<T>,
    ): T {
        beforeRead(path)
        return started { session.firestore().read(path) }.await()
    }

    /** [page] without an `updatedBy` that the copy holds as [uid]'s (above), and without an update left empty. */
    private suspend fun unedited(
        listId: String,
        uid: String,
        page: List<Anonymise>,
    ): List<Anonymise> =
        page.mapNotNull { update ->
            val own =
                update.updatedBy &&
                    try {
                        started {
                            session
                                .firestore()
                                .document(
                                    "lists/$listId/items/${update.itemId}",
                                ).get(Source.CACHE)
                        }.await()
                            .getString("updatedBy") == uid
                    } catch (expected: FirebaseFirestoreException) {
                        false // not in the copy: the rules decide
                    }
            if (own) update.copy(updatedBy = false).takeIf { it.createdBy } else update
        }

    /** [page] as one batch of `update()`s, each setting only its nulled keys to null; awaited. */
    private suspend fun commit(
        listId: String,
        page: List<Anonymise>,
    ) {
        started {
            val db = session.firestore()
            val batch = db.batch()
            page.forEach { update ->
                val nulled =
                    listOfNotNull("createdBy".takeIf { update.createdBy }, "updatedBy".takeIf { update.updatedBy })
                batch.update(db.document("lists/$listId/items/${update.itemId}"), nulled.associateWith { null })
            }
            batch.commit()
        }.await()
    }

    private companion object {
        /** The first pass and up to two more, each on a read again after a benign failure. */
        const val PASSES = 3
    }
}
