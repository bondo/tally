package dk.bjarkebjarke.tally.data.list

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.household.started
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.household.CurrentMembership
import dk.bjarkebjarke.tally.domain.list.ListDeletion
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.tasks.await

/**
 * PLAN 3.1 Delete list's resume at an app start (M2-21.1, `Lists.finishDeletes`): `waitForPendingWrites()` first, so a
 * flag this phone queued before its process ended reaches the server before any query. Then the server queries
 * `createdBy == uid` and, while [membership] names a household, `sharedWith == householdId`, each with `deleting ==
 * true` (equality filters only, M2.md L11; a failed query, denied or offline, skips only itself), and a
 * [ListDeletePass] on each list found; [after] runs after each [PassStep] (tests).
 */
internal class ListDeleteResume(
    private val session: FirestoreSession,
    private val auth: FirebaseAuth,
    private val membership: CurrentMembership,
    private val after: suspend (PassStep) -> Unit,
) {
    suspend fun run(): Map<String, ListDeletion> {
        val uid = auth.currentUser?.uid
        val db = session.firestore()
        if (uid == null || !acknowledged(db)) return emptyMap()
        val household =
            membership
                .current()
                .first()
                ?.takeIf { it.uid == uid }
                ?.householdId
        val found = flagged(db, "createdBy", uid) + household?.let { flagged(db, "sharedWith", it) }.orEmpty()
        return found.distinctBy { it.id }.associate { it.id to ListDeletePass(it, after).run {} }
    }

    /** Whether the server holds every write [db] queued; false when the user changed first or a sign-out ended it. */
    private suspend fun acknowledged(db: FirebaseFirestore): Boolean =
        try {
            started { db.waitForPendingWrites() }.await()
            true
        } catch (expected: FirebaseFirestoreException) {
            false
        }

    /** The lists with [field] == [value] and the flag, from the server; none when the query fails. */
    private suspend fun flagged(
        db: FirebaseFirestore,
        field: String,
        value: String,
    ): List<DocumentReference> =
        try {
            started {
                db
                    .collection("lists")
                    .whereEqualTo(field, value)
                    .whereEqualTo(ListDeletePass.DELETING, true)
                    .get(Source.SERVER)
            }.await().documents.map { it.reference }
        } catch (expected: FirebaseFirestoreException) {
            emptyList() // denied or offline: this query only
        }
}
