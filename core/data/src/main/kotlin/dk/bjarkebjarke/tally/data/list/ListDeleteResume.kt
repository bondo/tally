package dk.bjarkebjarke.tally.data.list

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.household.started
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.data.session.startedWithRoom
import dk.bjarkebjarke.tally.domain.household.CurrentMembership
import dk.bjarkebjarke.tally.domain.list.FinishedDeletes
import dk.bjarkebjarke.tally.domain.list.FreeSpace
import dk.bjarkebjarke.tally.domain.list.HistoryBudget
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.tasks.await

/**
 * PLAN 3.1 Delete list's resume at an app start (M2-21.1, `Lists.finishDeletes`): `waitForPendingWrites()` first, so a
 * flag this phone queued before its process ended reaches the server before any query. Then the server queries
 * `createdBy == uid` and, while [membership] names a household, `sharedWith == householdId`, each with `deleting ==
 * true` (equality filters only, M2.md L11; a failed query, denied or offline, skips only itself), and a
 * [ListDeletePass] on each list found; [after] runs after each [PassStep] (tests). A `Source.SERVER` result still shows
 * this phone's pending writes, so a list whose flag was queued after the wait began is skipped (R1-02 of #853): its
 * items may not be read before the flag is on the server, and the delete that queued it, or the next start, ends it.
 * The run is [FinishedDeletes.answered] when the wait ended, the household could be read and each query was answered or
 * denied (M2-173, #874); with too little free space on the phone ([FreeSpace]) nothing is queried, as Firestore stores
 * what it reads, and the run is not answered (M2-372.4). The lists share the day's [HistoryBudget] (M3-12.1.2);
 * those that stopped only for it are [FinishedDeletes.waiting].
 */
internal class ListDeleteResume(
    private val session: FirestoreSession,
    private val auth: FirebaseAuth,
    private val membership: CurrentMembership,
    private val after: suspend (PassStep) -> Unit,
) {
    suspend fun run(): FinishedDeletes {
        val uid = auth.currentUser?.uid
        val db = session.firestore()
        if (uid == null || !acknowledged(db) || !FreeSpace.enough(session.freeSpace())) {
            return FinishedDeletes(emptyMap(), answered = false)
        }
        val own = flagged(db, "createdBy", uid) // before membership, whose first read can wait for the server (S1-02)
        val user = membership.current().first()?.takeIf { it.uid == uid } // null also when its listener failed
        val household = user?.householdId
        val shared =
            when {
                user == null -> null
                household == null -> emptyList()
                else -> flagged(db, "sharedWith", household)
            }
        val found = own.orEmpty() + shared.orEmpty()
        val passes = session.deletePasses
        val lists = found.distinctBy { it.id }.associate { it.id to ListDeletePass(session, it, uid, passes, after) }
        val ended = lists.mapValues { (_, pass) -> pass.runInDay {} }
        return FinishedDeletes(ended, own != null && shared != null, lists.filterValues { it.waits }.keys)
    }

    /** Whether the server holds every write [db] queued; false when the user changed first or a sign-out ended it. */
    private suspend fun acknowledged(db: FirebaseFirestore): Boolean =
        try {
            started { db.waitForPendingWrites() }.await()
            true
        } catch (expected: FirebaseFirestoreException) {
            false
        }

    /**
     * The lists with [field] == [value] and the flag on the server, not by a pending write; none when the rules deny
     * the query, and null when the server did not answer it (offline, or an instance a sign-out terminated).
     */
    private suspend fun flagged(
        db: FirebaseFirestore,
        field: String,
        value: String,
    ): List<DocumentReference>? =
        try {
            session
                .startedWithRoom {
                    db
                        .collection("lists")
                        .whereEqualTo(field, value)
                        .whereEqualTo(ListDeletePass.DELETING, true)
                        .get(Source.SERVER)
                }.await()
                .documents
                .filterNot { it.metadata.hasPendingWrites() }
                .map { it.reference }
        } catch (expected: FirebaseFirestoreException) {
            if (expected.code == PERMISSION_DENIED) emptyList() else null // this query only
        }
}
