package dk.bjarkebjarke.tally.data.household

import android.util.Log
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.data.shape.HouseholdPayloads
import dk.bjarkebjarke.tally.data.shape.toFirestore
import dk.bjarkebjarke.tally.domain.household.InviteResult
import dk.bjarkebjarke.tally.domain.household.Invites
import kotlinx.coroutines.tasks.await

/** The household's invite window as the server holds it: the count and the window's start (epoch millis). */
internal data class InviteWindow(
    val invitesInWindow: Long?,
    val startMs: Long?,
)

/** How a commit of [InviteWire] ended: not by throwing, so that the decisions can be tested off the device. */
internal sealed interface Committed {
    data object Done : Committed

    /** The rules said no: this send wrote nothing (an earlier send may have). */
    data object Denied : Committed

    /** Any other failure: the server may or may not have taken the batch. */
    data class Failed(
        val cause: Exception,
    ) : Committed
}

/** What [FirestoreInviteCount] needs from Firestore, apart from it so the decisions can be tested (#1051). */
internal interface InviteWire {
    /** The invite and the household count update in one batch. */
    suspend fun commit(
        householdId: String,
        code: String,
        invite: Map<String, Any?>,
        opensWindow: Boolean,
    ): Committed

    /** Whether the server holds the invite [code]; null when that could not be read (a denial reads as not held). */
    suspend fun written(code: String): Boolean?

    /** The household doc's invite window, read from the server; a failure throws [FirebaseFirestoreException]. */
    suspend fun window(householdId: String): InviteWindow
}

/**
 * The invite and the household update that counts it in one batch (PLAN 3.1 Create invite, the invite cap, M2-15): a
 * new window at the server's time or +1, as [Invites.opensWindow] guessed; a denied guess is tried once with the other
 * shape. When both are denied, a held invite is created (a resent batch); else the household doc, read again, says
 * whether the limit is why (M2-15.2).
 */
internal class FirestoreInviteCount(
    private val wire: InviteWire,
    private val clock: () -> Long,
) {
    constructor(session: FirestoreSession, clock: () -> Long) : this(FirestoreInviteWire(session), clock)

    /** The made invite, the limit state or a refusal by the rules; a failure other than a denial throws. */
    suspend fun write(
        householdId: String,
        code: String,
        invite: Map<String, Any?>,
        opensWindow: Boolean,
    ): InviteResult =
        when (val first = commit(householdId, code, invite, opensWindow)) {
            Committed.Denied -> otherShape(householdId, code, invite, !opensWindow)
            else -> first.result(code)
        }

    private suspend fun otherShape(
        householdId: String,
        code: String,
        invite: Map<String, Any?>,
        opensWindow: Boolean,
    ): InviteResult =
        when (val second = commit(householdId, code, invite, opensWindow)) {
            Committed.Denied -> deniedTwice(householdId, code)
            else -> second.result(code)
        }

    private suspend fun commit(
        householdId: String,
        code: String,
        invite: Map<String, Any?>,
        opensWindow: Boolean,
    ): Committed = wire.commit(householdId, code, invite, opensWindow)

    /**
     * Created when the commit was. A commit that failed otherwise may have come after the server took it (the session
     * restarted, the answer was lost: #1051), so the invite, a code made for this call alone, is looked up first: held,
     * it is created; not held or not readable, the failure is thrown.
     */
    private suspend fun Committed.result(code: String): InviteResult =
        when (this) {
            Committed.Done -> InviteResult.Created(code)
            is Committed.Failed -> if (wire.written(code) == true) InviteResult.Created(code) else throw cause
            Committed.Denied -> error("a denial has no result")
        }

    /**
     * Both shapes denied: nothing was written, unless the server took the batch and the SDK sent it again, which the
     * rules deny as an update of an existing invite. A held invite is created; else the household doc says whether the
     * limit is why (M2-15.2).
     */
    private suspend fun deniedTwice(
        householdId: String,
        code: String,
    ): InviteResult = if (wire.written(code) == true) InviteResult.Created(code) else limitOrRefused(householdId)

    private suspend fun limitOrRefused(householdId: String): InviteResult {
        val window = wire.window(householdId)
        val resetsAt = Invites.limitResetsAt(window.invitesInWindow, window.startMs, clock())
        return if (resetsAt == null) InviteResult.Refused else InviteResult.LimitReached(resetsAt)
    }
}

/** The tag of the app's Firestore warnings, which the device tests print on a failure. */
internal const val LOG_TAG = "Firestore"

/** [InviteWire] over the session's Firestore instance, asked at every use. */
internal class FirestoreInviteWire(
    private val session: FirestoreSession,
) : InviteWire {
    override suspend fun commit(
        householdId: String,
        code: String,
        invite: Map<String, Any?>,
        opensWindow: Boolean,
    ): Committed {
        val db = session.firestore()
        return try {
            started {
                db
                    .batch()
                    .set(db.document("$INVITES/$code"), invite.toFirestore())
                    .update(
                        db.document("$HOUSEHOLDS/$householdId"),
                        HouseholdPayloads.inviteCount(code, opensWindow).toFirestore(),
                    ).commit()
            }.await()
            Committed.Done
        } catch (failed: FirebaseFirestoreException) {
            // The code is a secret of the invite: only the status is logged (#1051, which path ran on a device).
            Log.w(LOG_TAG, "invite commit (opens window: $opensWindow): ${failed.code}")
            if (failed.code == PERMISSION_DENIED) Committed.Denied else Committed.Failed(failed)
        }
    }

    override suspend fun written(code: String): Boolean? =
        runCatching { started { session.firestore().document("$INVITES/$code").get(Source.SERVER) }.await().exists() }
            .getOrElse {
                // Denied: a code that does not exist, or one not readable now; either way not known to be held.
                if (it !is FirebaseFirestoreException) throw it
                Log.w(LOG_TAG, "invite look-up: ${it.code}")
                if (it.code == PERMISSION_DENIED) false else null
            }

    override suspend fun window(householdId: String): InviteWindow {
        val household = started { session.firestore().document("$HOUSEHOLDS/$householdId").get(Source.SERVER) }.await()
        return InviteWindow(household.getLong(INVITES_IN_WINDOW), household.getTimestamp(INVITE_WINDOW)?.toDate()?.time)
    }
}
