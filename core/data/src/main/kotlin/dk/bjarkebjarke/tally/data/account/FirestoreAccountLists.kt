package dk.bjarkebjarke.tally.data.account

import com.google.android.gms.tasks.Task
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code.NOT_FOUND
import com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.household.started
import dk.bjarkebjarke.tally.data.list.DeletePasses
import dk.bjarkebjarke.tally.data.list.ListDeletePass
import dk.bjarkebjarke.tally.data.list.PassStep
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.data.session.startedWithRoom
import dk.bjarkebjarke.tally.data.shape.ItemPayloads
import dk.bjarkebjarke.tally.data.shape.ListPayloads
import dk.bjarkebjarke.tally.data.shape.toFirestore
import dk.bjarkebjarke.tally.domain.account.OwnLists
import dk.bjarkebjarke.tally.domain.list.HistoryBudget
import dk.bjarkebjarke.tally.domain.list.ListDeletion
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.time.withTimeoutOrNull

/**
 * The list calls of AUTH-04 (PLAN 3.1 Account deletion; M2-40) on the session's instance, which DeleteAccount makes
 * through FirebaseAccountDeletion (M2-24). Each is for the signed-in [uid] only, lists from the server first
 * (offline that fails at once), then waits till the server holds this phone's queued writes, so a run again after a
 * process that ended anywhere finds only what is left (P7). Each answers whether nothing is left for this caller to
 * do ([OwnLists] also why not), goes through every list even after one fails, and throws nothing but
 * `CancellationException`; a write sent as the connection drops stays queued and its wait suspends, as in Delete list.
 * With too little free space on the phone a call ends as it does offline: that is looked at before the lists and the
 * items are asked for, as Firestore stores what it reads, and before each flag and page ([startedWithRoom], M2-372.4).
 * The history of the lists is deleted within [HistoryBudget.WITH_ACCOUNT] entries a day (M3.md H16): a list that is
 * over it is left for a later day, and so is every list once the day is over ([HistoryBudget.over]), as what holds a
 * page up would hold them up too. No entry of another person's list goes ([HistoryBudget.OF_ANOTHER]).
 * [beforePage] and [afterStep]: the tests' hooks.
 */
class FirestoreAccountLists internal constructor(
    private val session: FirestoreSession,
    private val auth: FirebaseAuth,
    private val beforePage: suspend (listId: String, itemIds: List<String>) -> Unit,
    private val afterStep: suspend (PassStep) -> Unit,
) {
    private val logs = OwnLogs(session, afterStep)

    /**
     * The own-uid anonymise (M2.md L6, the anonymise rule of M2-12): on every list shared with [householdId] that
     * another person created, `createdBy` and `updatedBy` set to null where they are [uid] (one server query on each,
     * L11), in pages of [PAGE] items, each one batch of `update()`s naming only the keys it nulls, so `updatedAt`,
     * `have` and the counters stay. A list flagged `deleting` is not anonymised (the rules deny item updates there):
     * its delete is finished instead ([ListDeletePass]), which removes the items; what is left of its history then is
     * for whoever still sees the list (M3.md H11, H16), and nothing for this caller. Then, on either, their own logs
     * are closed ([OwnLogs], M3-13). A page that fails because an item changed (denied) or went (NOT_FOUND) in between
     * reads the list again from the server and queries again, [PASSES] passes at most; a list that can no longer be
     * read (gone, unshared) is done, and its logs stay open while its items may hold the uid. A denied list query (the
     * caller is no longer a member) is done too: nothing is left that the caller may write, and the lazy anonymise of
     * Q1 A (M2-25) nulls the uid when a member opens the list. False when not signed in as [uid], offline, or a list
     * is left unfinished, also as a page of a flagged one without an answer ended the day.
     */
    suspend fun anonymiseOwnItems(
        uid: String,
        householdId: String,
    ): Boolean {
        val shared =
            listed(uid, "sharedWith", householdId) { failure ->
                emptyList<DocumentSnapshot>().takeIf { failure.code == PERMISSION_DENIED }
            } ?: return false
        return shared
            .filter { it.getString(CREATED_BY) != uid }
            .map { list ->
                !session.historyBudget.over() &&
                    if (list.flagged()) finishOthers(uid, list.reference) else anonymiseOn(uid, list.reference)
            }.all { it }
    }

    /**
     * The delete of every list [uid] created, private or shared, with every item on it, also the items others added
     * (AUTH-04.1): each list the server query `createdBy == uid` finds is flagged and deleted as Delete list does
     * (M2.md L4, [ListDeletePass]); one already flagged (a delete that ended after its flag) is not flagged again.
     * Every flag is queued before the first pass, and the server takes this phone's writes in their order: a page that
     * ends the day leaves no list that another phone still shows (AUTH-04.5). Once the day is over nothing is sent, no
     * flag either ([OwnLists.Waiting]). The worst end of them; [OwnLists.Left] also when not signed in as [uid] or
     * offline.
     */
    suspend fun deleteOwnLists(uid: String): OwnLists {
        val own = listed(uid, CREATED_BY, uid) { null } ?: return OwnLists.Left
        val passes = session.deletePasses // of the flags' instance, also when a sign-out comes between
        val over = session.historyBudget.over()
        val flags = own.map { if (over || it.flagged()) null else flag(it.reference) }
        return own
            .zip(flags) { list, flag -> if (over) OwnLists.Waiting else delete(uid, list.reference, passes, flag) }
            .maxOrNull() ?: OwnLists.Gone
    }

    /** Delete list's flag (Update list shape 4), queued. */
    private suspend fun flag(list: DocumentReference): Task<*> =
        session
            .startedWithRoom { list.update(ListPayloads.deleting().toFirestore()) }
            .also { afterStep(PassStep.FLAG) }

    /**
     * The lists with [field] == [value] from the server, once the server also holds every write this phone queued (a
     * page or flag of a run that ended); null when not signed in as [uid], and on a failure what [failed] makes of it.
     * One of those writes can be a page without an answer (H16). So once the day is over ([HistoryBudget.over]) it
     * waits only when there are no lists, and never longer than a page may take ([HistoryBudget.answerIn]): then null.
     */
    private suspend fun listed(
        uid: String,
        field: String,
        value: String,
        failed: (FirebaseFirestoreException) -> List<DocumentSnapshot>?,
    ): List<DocumentSnapshot>? {
        if (auth.currentUser?.uid != uid) return null
        val db = session.firestore()
        return try {
            val asked = session.startedWithRoom { db.collection("lists").whereEqualTo(field, value).get(Source.SERVER) }
            val lists = asked.await()
            val waits = lists.isEmpty || !session.historyBudget.over()
            val limit = session.historyBudget.answerIn
            val sent = !waits || withTimeoutOrNull(limit) { session.awaitPendingWrites() } == true
            lists.documents.takeIf { sent }
        } catch (e: FirebaseFirestoreException) {
            failed(e)
        }
    }

    /**
     * The pass of the own [list], once the server holds its queued [flag]; null: it was [flagged] before ([finish]). On
     * the instance a sign-out terminated, or with no room for it, the flag is a failed task, so the pass ends
     * [ListDeletion.Left]. Not begun once the day is over.
     */
    private suspend fun delete(
        uid: String,
        list: DocumentReference,
        passes: DeletePasses,
        flag: Task<*>?,
    ): OwnLists {
        val pass = ListDeletePass(session, list, uid, passes, afterStep)
        return when {
            session.historyBudget.over() -> OwnLists.Waiting
            flag == null -> pass.left(finish(pass, list, HistoryBudget.WITH_ACCOUNT))
            else -> pass.left(pass.run(HistoryBudget.WITH_ACCOUNT) { flag.await() })
        }
    }

    /**
     * The [pass] of a [list] someone flagged, once the server holds every write this phone queued: a `Source.SERVER`
     * read shows pending writes, so a flag of this phone's may not be on the server yet (PLAN 3.1 Delete list).
     */
    private suspend fun finish(
        pass: ListDeletePass,
        list: DocumentReference,
        limit: Int,
    ): ListDeletion = pass.run(limit) { started { list.firestore.waitForPendingWrites() }.await() }

    /**
     * [finish] of the flagged [list] of another person, then the close of the own logs that are left. Not of a list
     * that could no longer be read before its items were gone, as they may hold the uid; and not once the day is over:
     * a close would wait behind the page without an answer.
     */
    private suspend fun finishOthers(
        uid: String,
        list: DocumentReference,
    ): Boolean {
        val pass = ListDeletePass(session, list, uid, session.deletePasses, afterStep)
        val left = pass.left(finish(pass, list, HistoryBudget.OF_ANOTHER))
        return left != OwnLists.Left && !session.historyBudget.over() && (!pass.emptied || logs.close(list, uid))
    }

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
            logs.close(list, uid)
        } catch (e: FirebaseFirestoreException) {
            if (e.code == PERMISSION_DENIED || e.code == NOT_FOUND) afterFailedPage(uid, list) else false
        }

    /**
     * [list] read again from the server: done when the rules deny it (gone, or no longer readable: a get of a gone list
     * reads no `resource`); its delete finished when it is flagged; null (pass again) when it is readable, not flagged.
     */
    private suspend fun afterFailedPage(
        uid: String,
        list: DocumentReference,
    ): Boolean? =
        try {
            if (session.startedWithRoom { list.get(Source.SERVER) }.await().flagged()) finishOthers(uid, list) else null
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
            val found = session.startedWithRoom { list.collection("items").whereEqualTo(field, uid).get(Source.SERVER) }
            found.await().documents.forEach { named[it.reference] = named[it.reference].orEmpty() + field }
        }
        for (page in named.entries.chunked(PAGE)) {
            beforePage(list.id, page.map { it.key.id })
            session
                .startedWithRoom {
                    list.firestore
                        .batch()
                        .apply {
                            page.forEach { (item, keys) ->
                                update(
                                    item,
                                    ItemPayloads
                                        .anonymised(
                                            CREATED_BY in keys,
                                            UPDATED_BY in keys,
                                        ).toFirestore(),
                                )
                            }
                        }.commit()
                }.await()
        }
    }

    internal companion object {
        /** Items per anonymise batch (M2.md L10, ADR 0002 (e)). */
        const val PAGE = 5

        /** The first pass and up to two more, each after a page that failed because an item changed or went. */
        const val PASSES = 3
        private const val CREATED_BY = "createdBy"
        private const val UPDATED_BY = "updatedBy"
    }
}

/** Whether the list doc is flagged `deleting` (M2.md L4). */
private fun DocumentSnapshot.flagged() = getBoolean(ListDeletePass.DELETING) == true

/** How this pass, which [ended] so, left its list. */
private fun ListDeletePass.left(ended: ListDeletion): OwnLists =
    when {
        ended == ListDeletion.Deleted -> OwnLists.Gone
        waits -> OwnLists.Waiting
        else -> OwnLists.Left
    }
