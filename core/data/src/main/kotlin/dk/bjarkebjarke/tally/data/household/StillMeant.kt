package dk.bjarkebjarke.tally.data.household

import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code.ABORTED
import com.google.firebase.firestore.Transaction
import dk.bjarkebjarke.tally.data.session.transaction
import dk.bjarkebjarke.tally.domain.household.OwnMember
import dk.bjarkebjarke.tally.domain.household.wayOutStands
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.tasks.await
import java.time.Instant

/**
 * Whether a write of the user's way out of a household still has its reason: [holds] of the docs at [paths], in that
 * order ([sendIfStillMeant]). The user can have done the same on another device, and be in a household again. Also of
 * the delete of a shared list, which others can have changed (`SharedListFlag`, M2-330.1), and of a share or stop
 * sharing (`SharingChange`, M2-333).
 */
internal class StillMeant(
    val paths: List<String>,
    val holds: (List<DocumentSnapshot>) -> Boolean,
)

/**
 * For the self-heal and Delete household: the user [uid] is in no other household than [householdId] ([wayOutStands]).
 * A rejoin of the same one, after a removal, shows only as a change of the doc after this read.
 */
internal fun inNoOtherHousehold(
    uid: String,
    householdId: String,
) = StillMeant(listOf("users/$uid")) { (user) -> wayOutStands(householdId, user.stringOrNull(HOUSEHOLD_ID)) }

/**
 * For the Leave: the user [uid] is in no other household than [householdId] and did not join it again since [member],
 * their own member doc as the Leave began.
 */
internal fun notJoinedAgain(
    uid: String,
    householdId: String,
    member: DocumentSnapshot,
) = StillMeant(listOf("users/$uid", member.reference.path)) { (user, now) ->
    wayOutStands(householdId, user.stringOrNull(HOUSEHOLD_ID), then = member.ownMember(), now = now.ownMember())
}

private fun DocumentSnapshot.ownMember(): OwnMember? =
    if (exists()) {
        val joinedAt = this["joinedAt"] as? Timestamp
        OwnMember(joinedAt?.let { Instant.ofEpochSecond(it.seconds, it.nanoseconds.toLong()) })
    } else {
        null
    }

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
        db.transaction(ONE_ATTEMPT) { transaction ->
            if (!meant.holds(meant.paths.map { transaction.get(db.document(it)) }) || !caller.isActive) {
                throw FirebaseFirestoreException("no longer meant", ABORTED)
            }
            writes(transaction)
        }
    }.await()
}
