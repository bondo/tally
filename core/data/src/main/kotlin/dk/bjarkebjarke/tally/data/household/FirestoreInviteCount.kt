package dk.bjarkebjarke.tally.data.household

import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.household.InviteResult
import dk.bjarkebjarke.tally.domain.household.Invites
import kotlinx.coroutines.tasks.await

/**
 * The invite and the household update that counts it in one batch (PLAN 3.1 Create invite, the invite cap, M2-15): a
 * new window at the server's time or +1, as [Invites.opensWindow] guessed; a denied guess is tried once with the other
 * shape. When both are denied nothing was written, and the household doc, read again, says whether the limit is why
 * (M2-15.2).
 */
internal class FirestoreInviteCount(
    private val session: FirestoreSession,
    private val clock: () -> Long,
) {
    /** The made invite, the limit state or a failure; a failure other than a denial throws. */
    suspend fun write(
        householdId: String,
        code: String,
        invite: Map<String, Any?>,
        opensWindow: Boolean,
    ): InviteResult =
        try {
            batch(householdId, code, invite, opensWindow)
            InviteResult.Created(code)
        } catch (denied: FirebaseFirestoreException) {
            if (denied.code != PERMISSION_DENIED) throw denied
            otherShape(householdId, code, invite, !opensWindow)
        }

    private suspend fun otherShape(
        householdId: String,
        code: String,
        invite: Map<String, Any?>,
        opensWindow: Boolean,
    ): InviteResult =
        try {
            batch(householdId, code, invite, opensWindow)
            InviteResult.Created(code)
        } catch (denied: FirebaseFirestoreException) {
            if (denied.code != PERMISSION_DENIED) throw denied
            limitOrFailed(householdId)
        }

    private suspend fun limitOrFailed(householdId: String): InviteResult {
        val household = started { session.firestore().document("$HOUSEHOLDS/$householdId").get(Source.SERVER) }.await()
        val resetsAt =
            Invites.limitResetsAt(
                household.getLong(INVITES_IN_WINDOW),
                household.getTimestamp(INVITE_WINDOW)?.toDate()?.time,
                clock(),
            )
        return if (resetsAt == null) InviteResult.Failed else InviteResult.LimitReached(resetsAt)
    }

    private suspend fun batch(
        householdId: String,
        code: String,
        invite: Map<String, Any?>,
        opensWindow: Boolean,
    ) {
        val db = session.firestore()
        val count =
            if (opensWindow) {
                mapOf(
                    INVITE_WINDOW to NOW,
                    INVITES_IN_WINDOW to 1,
                )
            } else {
                mapOf(INVITES_IN_WINDOW to FieldValue.increment(1))
            }
        val counted = count + ("countedInvite" to Invites.countedInvite(code))
        started {
            db
                .batch()
                .set(db.document("$INVITES/$code"), invite)
                .update(db.document("$HOUSEHOLDS/$householdId"), counted)
                .commit()
        }.await()
    }
}
