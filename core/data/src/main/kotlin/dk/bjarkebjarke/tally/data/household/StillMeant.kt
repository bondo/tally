package dk.bjarkebjarke.tally.data.household

import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code.ABORTED
import com.google.firebase.firestore.Transaction
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.tasks.await

/**
 * Whether a write of the user's way out of a household still has its reason: [holds] of the docs at [paths], in that
 * order, which [sendIfStillMeant] reads. The user can have been through the same on another device, and be in a
 * household again.
 */
internal class StillMeant(
    val paths: List<String>,
    val holds: (List<DocumentSnapshot>) -> Boolean,
)

/**
 * For the self-heal and Delete household: the user [uid] is in no other household than [householdId]. A rejoin of the
 * same one, after a removal, shows only as a change of the doc after this read.
 */
internal fun inNoOtherHousehold(
    uid: String,
    householdId: String,
) = StillMeant(listOf("users/$uid")) { (user) -> user.inNoOther(householdId) }

/**
 * For the Leave: the user [uid] is in no other household than [householdId] and did not join it again since [member],
 * their own member doc as the Leave began.
 */
internal fun notJoinedAgain(
    uid: String,
    householdId: String,
    member: DocumentSnapshot,
) = StillMeant(listOf("users/$uid", member.reference.path)) { (user, now) ->
    user.inNoOther(householdId) && (!now.exists() || now[JOINED_AT] == member[JOINED_AT])
}

private fun DocumentSnapshot.inNoOther(householdId: String) = (this[HOUSEHOLD_ID] ?: householdId) == householdId

/**
 * [writes] as a transaction with [ONE_ATTEMPT], which goes outside the write queue (M2-156.1): one the connection drops
 * on fails, and does not wait on the phone for the next connection, when the user can be in a household again and have
 * shared the lists again. It can still be on its way for up to about a minute on a connection that hangs. So it reads
 * [meant]'s docs first: nothing is sent when that no longer holds, or when the caller gave up (the self-heal's
 * time limit), and the server refuses the writes when one changed after the read. A caller that tries again after
 * the rules' denial asks again. Throws any failure as Firestore's.
 */
internal suspend fun sendIfStillMeant(
    db: FirebaseFirestore,
    meant: StillMeant,
    writes: (Transaction) -> Unit,
) {
    val caller = currentCoroutineContext().job
    started {
        val docs = meant.paths.map(db::document)
        db.runTransaction(ONE_ATTEMPT) { transaction ->
            if (!meant.holds(docs.map(transaction::get)) || !caller.isActive) {
                throw FirebaseFirestoreException("no longer meant", ABORTED)
            }
            writes(transaction)
        }
    }.await()
}

private const val JOINED_AT = "joinedAt"
