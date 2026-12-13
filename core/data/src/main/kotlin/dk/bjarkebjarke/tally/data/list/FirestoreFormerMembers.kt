package dk.bjarkebjarke.tally.data.list

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestoreException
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
 * list to run on its first snapshots from the server (M2-25.1 calls it). It nulls the uids [FormerMembers] names, with
 * the household's members read from the server, never from the phone's copy (a cached member set can miss a person
 * who rejoined, or hold one who left), and the caller's own uid always counted as current. When no uid is anyone's but
 * the list's creator's and the caller's, there is no member read. Each page of [FormerMembers.PAGE] items is one batch
 * of `update()`s, each naming only the keys it nulls, so `updatedAt` stays and an edit is never undone.
 *
 * A failed page ends the pass: a denial because an item changed in between or a person rejoined is benign (no
 * SYNC-02 message, the page held nothing the user wrote), as is a member read offline, signed out or the instance a
 * sign-out terminated; the next open tries again (M2-25.1 adds the read again and retry of PLAN 3.2). A page sent
 * when the connection drops stays in the write queue and its wait suspends till the server answers; cancelling the
 * caller leaves it queued, and the rules check it when it is sent, so the caller must not wait on this call.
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
        val current = current(uid, list, items) ?: return
        try {
            FormerMembers.pages(list, current, items).forEach {
                beforePage(it.map(Anonymise::itemId))
                commit(list.id, it)
            }
        } catch (expected: FirebaseFirestoreException) {
            // benign, above
        }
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
            val path = "households/$householdId/members"
            beforeRead(path)
            started { session.firestore().collection(path).get(Source.SERVER) }
                .await()
                .documents
                .map { it.id }
                .toSet()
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
}
