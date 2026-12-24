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
 * Whether a write of the user's way out of a household still has its reason: [holds] of the doc at [path], which
 * [sendIfStillMeant] reads. The user can have been through the same on another device, and be in a household again.
 */
internal class StillMeant(
    val path: String,
    val holds: (DocumentSnapshot) -> Boolean,
)

/**
 * For the self-heal and Delete household: the user [uid] is in no other household than [householdId]. A rejoin of the
 * same one, after a removal, shows only as a change of the doc after this read.
 */
internal fun inNoOtherHousehold(
    uid: String,
    householdId: String,
) = StillMeant("users/$uid") { user -> (user[HOUSEHOLD_ID] ?: householdId) == householdId }

/** For the Leave: the user did not join again since [member], their own member doc as the Leave began. */
internal fun notJoinedAgain(member: DocumentSnapshot) =
    StillMeant(member.reference.path) { now -> !now.exists() || now[JOINED_AT] == member[JOINED_AT] }

/**
 * [writes] as a transaction with [ONE_ATTEMPT], which goes outside the write queue (M2-156.1): one the connection drops
 * on fails, and does not wait on the phone for the next connection, when the user can be in a household again and have
 * shared the lists again. It can still be on its way for up to about a minute on a connection that hangs. So it reads
 * [meant]'s doc first: nothing is sent when that no longer holds, or when the caller gave up (the self-heal's
 * time limit), and the server refuses the writes when the doc changed after the read. A caller that tries again after
 * the rules' denial asks again. Throws any failure as Firestore's.
 */
internal suspend fun sendIfStillMeant(
    db: FirebaseFirestore,
    meant: StillMeant,
    writes: (Transaction) -> Unit,
) {
    val caller = currentCoroutineContext().job
    started {
        val doc = db.document(meant.path)
        db.runTransaction(ONE_ATTEMPT) { transaction ->
            if (!meant.holds(transaction.get(doc)) || !caller.isActive) {
                throw FirebaseFirestoreException("no longer meant", ABORTED)
            }
            writes(transaction)
        }
    }.await()
}

private const val JOINED_AT = "joinedAt"
