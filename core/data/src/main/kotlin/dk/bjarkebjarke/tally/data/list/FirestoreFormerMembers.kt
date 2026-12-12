package dk.bjarkebjarke.tally.data.list

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code.NOT_FOUND
import com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED
import com.google.firebase.firestore.QuerySnapshot
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.household.started
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.list.Anonymise
import dk.bjarkebjarke.tally.domain.list.FormerMembers
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.TallyList
import kotlinx.coroutines.tasks.await

/**
 * The lazy anonymise of former members over Firestore (M2-25; M2.md L6, Q1 A; PLAN 3.1 Items, 3.2), for the open
 * list to run once on its first snapshots from the server (M2-25.1 calls it). It nulls the uids [FormerMembers]
 * names, with the household's members read from the server, never from the phone's copy (a cached member set can miss
 * a person who rejoined, or hold one who left), and the caller's own uid always counted as current. When no uid is
 * anyone's but the list's creator's and the caller's, there is no member read. Each page of [FormerMembers.PAGE] items
 * is one batch of `update()`s, each naming only the keys it nulls, so `updatedAt` stays and an edit is never undone.
 *
 * A whole page fails when an item changed in between (another member edited it, so the rules deny it; or deleted it,
 * so its `update()` finds no document) or a person rejoined: that failure is benign (no SYNC-02 message, the page held
 * nothing the user wrote), and the list, its items and the members are read from the server again, for [ROUNDS]
 * passes at most. Any other failure (offline, signed out, the instance a sign-out terminated, a list gone or being
 * deleted) ends it: the next open tries again. [beforePage] runs before each page is sent: the tests' hook for a
 * change in between.
 */
internal class FirestoreFormerMembers(
    private val session: FirestoreSession,
    private val auth: FirebaseAuth,
    private val beforePage: suspend () -> Unit = {},
) {
    /** Nulls the former members' uids on [items] of [list], both as the phone read them from the server. */
    suspend fun anonymise(
        list: TallyList,
        items: List<ListItem>,
    ) {
        val uid = auth.currentUser?.uid ?: return
        var read: Pair<TallyList, List<ListItem>>? = list to items
        var rounds = 0
        while (read != null && denied(uid, read.first, read.second) && ++rounds < ROUNDS) read = reread(list.id)
    }

    /** Whether a page of [items]' anonymise failed as benign (above); false when it ended or failed otherwise. */
    private suspend fun denied(
        uid: String,
        list: TallyList,
        items: List<ListItem>,
    ): Boolean {
        val current = current(uid, list, items) ?: return false
        return try {
            for (page in FormerMembers.pages(list, current, items)) {
                beforePage()
                commit(list.id, page)
            }
            false
        } catch (expected: FirebaseFirestoreException) {
            expected.code == PERMISSION_DENIED || expected.code == NOT_FOUND
        }
    }

    /**
     * The caller's uid and, on a shared list, the members' from the server; null when no uid on [items] is anyone's
     * but the creator's and the caller's (no member read), or when the read fails.
     */
    private suspend fun current(
        uid: String,
        list: TallyList,
        items: List<ListItem>,
    ): Set<String>? {
        val own = setOf(uid)
        val household = list.sharedWith
        return when {
            FormerMembers.pages(list, own, items).isEmpty() -> null
            household == null -> own
            else -> members(household)?.plus(uid)
        }
    }

    /** The uids with a member doc in [householdId], from the server; null when the read fails. */
    private suspend fun members(householdId: String): Set<String>? =
        try {
            started { session.firestore().collection("households/$householdId/members").get(Source.SERVER) }
                .await()
                .documents
                .map { it.id }
                .toSet()
        } catch (expected: FirebaseFirestoreException) {
            null
        }

    /**
     * The list and its items from the server, without a document this phone has a write of unsent (a server read
     * shows those too); null when the read fails, or the list is gone, being deleted or has a write unsent.
     */
    private suspend fun reread(listId: String): Pair<TallyList, List<ListItem>>? =
        try {
            val list =
                started { session.firestore().document("lists/$listId").get(Source.SERVER) }
                    .await()
                    .takeIf { it.exists() && !it.metadata.hasPendingWrites() }
                    ?.let(ListDocs::toList)
                    ?.takeUnless(TallyList::deleting)
            list?.let {
                it to
                    serverItems(
                        started { session.firestore().collection("lists/$listId/items").get(Source.SERVER) }.await(),
                    )
            }
        } catch (expected: FirebaseFirestoreException) {
            null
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
        /** The first pass and up to two more, each on a fresh read after a benign failure. */
        const val ROUNDS = 3
    }
}

/** The items of [snapshot] without one this phone has a write of unsent: what the server holds (a read shows both). */
internal fun serverItems(snapshot: QuerySnapshot): List<ListItem> =
    snapshot.documents.filterNot { it.metadata.hasPendingWrites() }.mapNotNull(::item)
