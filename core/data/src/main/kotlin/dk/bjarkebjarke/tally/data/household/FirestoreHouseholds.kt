package dk.bjarkebjarke.tally.data.household

import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.Validation
import dk.bjarkebjarke.tally.domain.household.Deletion
import dk.bjarkebjarke.tally.domain.household.HouseholdNameStore
import dk.bjarkebjarke.tally.domain.household.Households
import dk.bjarkebjarke.tally.domain.household.InviteLookup
import dk.bjarkebjarke.tally.domain.household.Invites
import dk.bjarkebjarke.tally.domain.household.LEAVE_BATCH_INVITES
import dk.bjarkebjarke.tally.domain.household.Leaving
import dk.bjarkebjarke.tally.domain.household.Membership
import dk.bjarkebjarke.tally.domain.household.Removal
import dk.bjarkebjarke.tally.domain.household.Transfer
import dk.bjarkebjarke.tally.domain.household.inviteLookup
import dk.bjarkebjarke.tally.domain.household.leaveRefusal
import dk.bjarkebjarke.tally.domain.household.membership
import dk.bjarkebjarke.tally.domain.household.writeTries
import kotlinx.coroutines.tasks.await
import java.security.SecureRandom
import java.util.Date

/**
 * [Households] over Firestore (M1-18, M1-100, M1-31.2 to M1-31.5): the writes of PLAN 3.1 as the rules accept them
 * (M1-10 create household, M1-12 create invite and its read, M1-54 join, M1-11 Leave, Remove member in
 * [FirestoreRemoveMember], Transfer ownership in [FirestoreTransferOwnership] and M1-95 Delete household in
 * [FirestoreDeleteHousehold]), for the user Firebase Auth has
 * signed in, on [session]'s instance (M1-67). The reads a write depends on come from the server, so a call made offline
 * fails before anything is queued. The create invite's, the Leave's, the removal's, the transfer's and the deletion's
 * read of the live household doc saves its name in [names] (M1-101, PLAN 3.1 HH-06 household name); a Leave and a
 * finished deletion delete it.
 */
class FirestoreHouseholds(
    private val session: FirestoreSession,
    private val auth: FirebaseAuth,
    private val names: HouseholdNameStore,
    private val random: SecureRandom = SecureRandom(),
    private val clock: () -> Long = System::currentTimeMillis,
) : Households {
    private val removal = FirestoreRemoveMember(session, names)
    private val transfer = FirestoreTransferOwnership(session, names)
    private val deletion = FirestoreDeleteHousehold(session, names)

    /** The app's household writes (M1-19.3): on the default Firebase app's Auth, the session's. */
    constructor(session: FirestoreSession, names: HouseholdNameStore) : this(session, FirebaseAuth.getInstance(), names)

    /**
     * One batch: the household under a Firestore auto-id (P3), the caller's owner member doc (P1) with the
     * `displayName` copied from `users/{uid}.name` (P9), and `users/{uid}` set to it (the one-household check), as
     * [membership] allows.
     */
    override suspend fun create(name: String): Membership {
        val uid = auth.currentUser?.uid ?: return Membership.Failed
        val db = session.firestore()
        return try {
            val user = started { db.document("users/$uid").get(Source.SERVER) }.await()
            membership(user.getString(HOUSEHOLD_ID), user.getString("name")) { displayName ->
                val household = db.collection(HOUSEHOLDS).document()
                val fields = mapOf("createdBy" to uid, "createdAt" to NOW, OWNER_UID to uid, "deleted" to false)
                val owner = mapOf("role" to "owner", "displayName" to displayName, "joinedAt" to NOW)
                started {
                    db
                        .batch()
                        .set(household, fields + ("name" to Validation.normalizedName(name)))
                        .set(household.collection("members").document(uid), owner)
                        .update(user.reference, HOUSEHOLD_ID, household.id)
                        .commit()
                }.await()
                Membership.Member(household.id)
            }
        } catch (expected: FirebaseFirestoreException) {
            Membership.Failed
        }
    }

    /**
     * The household's name copied from the server (P2), created now by the caller, expiring as [Invites] says, in one
     * batch with the household update that counts it (PLAN 3.1 Create invite, the invite cap, M2-15): a new window or
     * +1, as [Invites.opensWindow] guesses from the household doc and the phone's clock; a denied guess is tried once
     * with the other shape. When both are denied nothing was written.
     */
    override suspend fun createInvite(householdId: String): String? {
        val uid = auth.currentUser?.uid ?: return null
        val db = session.firestore()
        return try {
            val household = started { db.document("$HOUSEHOLDS/$householdId").get(Source.SERVER) }.await()
            names.remember(householdId, stateOf(household)) // a read of the live household doc (HH-06 household name)
            val code = Invites.newCode(householdId, random)
            val expiresAt = Timestamp(Date(Invites.expiresAt(clock())))
            val invite = mapOf(HOUSEHOLD_ID to householdId, "createdBy" to uid, "expiresAt" to expiresAt)
            val fields = invite + mapOf("createdAt" to NOW, "householdName" to household.getString("name"))
            val opens = Invites.opensWindow(household.getTimestamp(INVITE_WINDOW)?.toDate()?.time, clock())
            try {
                countedInviteBatch(householdId, code, fields, opens)
            } catch (denied: FirebaseFirestoreException) {
                if (denied.code != PERMISSION_DENIED) throw denied
                countedInviteBatch(householdId, code, fields, !opens)
            }
            code
        } catch (expected: FirebaseFirestoreException) {
            null
        }
    }

    /**
     * The invite and the household's count, one of PLAN 3.1's two shapes: a new window opened at the server's time, or
     * +1 by increment (an absolute count would deny one of two members inviting at once); both set `countedInvite`.
     */
    private suspend fun countedInviteBatch(
        householdId: String,
        code: String,
        invite: Map<String, Any?>,
        opensWindow: Boolean,
    ) {
        val db = session.firestore()
        val count =
            if (opensWindow) {
                mapOf(INVITE_WINDOW to NOW, INVITES_IN_WINDOW to 1)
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

    /**
     * The invite read from the server, as [inviteLookup] shows it. The rules deny the read of a used, revoked or
     * never-made code and of one under a tombstone (PLAN 3.1 Read one invite), so a denied read is unusable.
     */
    override suspend fun invite(code: String): InviteLookup =
        when {
            !Invites.isWellFormed(code) -> {
                InviteLookup.Unusable
            }

            auth.currentUser == null -> {
                InviteLookup.Failed
            }

            else -> {
                try {
                    val invite = started { session.firestore().document("$INVITES/$code").get(Source.SERVER) }.await()
                    val expiresAt = invite.getTimestamp("expiresAt")?.toDate()?.time
                    inviteLookup(invite.getString("householdName"), expiresAt, clock())
                } catch (expected: FirebaseFirestoreException) {
                    if (expected.code == PERMISSION_DENIED) InviteLookup.Unusable else InviteLookup.Failed
                }
            }
        }

    /**
     * One batch (PLAN 3.1 Join): the caller's member doc (P1) with `viaInvite` the code and the `displayName` copied
     * from `users/{uid}.name` (P9), the invite's delete (single use), and `users/{uid}` set to its household (the
     * one-household check), as [membership] allows. The rules deny it for an expired, used, revoked or never-made
     * invite, one whose creator left, and under a tombstone: then nothing was written.
     */
    override suspend fun join(code: String): Membership {
        val uid = auth.currentUser?.uid
        return when {
            !Invites.isWellFormed(code) -> Membership.InviteUnusable
            uid == null -> Membership.Failed
            else -> joinBatch(uid, code)
        }
    }

    private suspend fun joinBatch(
        uid: String,
        code: String,
    ): Membership {
        val db = session.firestore()
        val householdId = Invites.householdId(code)
        return try {
            val user = started { db.document("users/$uid").get(Source.SERVER) }.await()
            membership(user.getString(HOUSEHOLD_ID), user.getString("name")) { displayName ->
                val member = mapOf("role" to "member", "displayName" to displayName, "joinedAt" to NOW)
                started {
                    db
                        .batch()
                        .set(db.document("$HOUSEHOLDS/$householdId/members/$uid"), member + ("viaInvite" to code))
                        .delete(db.document("$INVITES/$code"))
                        .update(user.reference, HOUSEHOLD_ID, householdId)
                        .commit()
                }.await()
                Membership.Member(householdId)
            }
        } catch (expected: FirebaseFirestoreException) {
            if (expected.code == PERMISSION_DENIED) Membership.InviteUnusable else Membership.Failed
        }
    }

    /**
     * PLAN 3.1 Leave, in [writeTries]: a denied write re-reads the household and the invites and tries again. Once
     * left, the household-name copy is deleted; one that could not be stays a copy of a household the user is no longer
     * in, which no HH-06 state shows (their `householdId` is null).
     */
    override suspend fun leave(householdId: String): Leaving {
        val uid = auth.currentUser?.uid ?: return Leaving.Failed
        val outcome = writeTries(Leaving.Failed) { leaveOnce(uid, householdId) }
        if (outcome == Leaving.Left) names.delete()
        return outcome
    }

    /**
     * One try, as [leaveRefusal] allows it; null when a write was denied, to be tried again. The caller's invites
     * to [householdId] (the plain member's query, PLAN 3.1 Query invites), those beyond [LEAVE_BATCH_INVITES]
     * deleted first in pages, then one batch (ADR 0002 (e)): the own member doc, the rest of the invites and the
     * users-doc clear, which the rules allow once the member doc is gone after the batch (M1-08). M2 unshares the
     * leaver's lists before the batch, so an interrupted Leave never leaves shared lists behind.
     */
    private suspend fun leaveOnce(
        uid: String,
        householdId: String,
    ): Leaving? =
        leaveRefusal(householdForWrite(session, names, householdId), uid) ?: try {
            val db = session.firestore()
            val inBatch = deleteInvitesBeyond(db, householdId, uid, LEAVE_BATCH_INVITES)
            started {
                db
                    .batch()
                    .delete(db.document("$HOUSEHOLDS/$householdId/members/$uid"))
                    .apply { inBatch.forEach { delete(db.document("$INVITES/$it")) } }
                    .update(db.document("users/$uid"), HOUSEHOLD_ID, null)
                    .commit()
            }.await()
            Leaving.Left
        } catch (expected: FirebaseFirestoreException) {
            if (expected.code == PERMISSION_DENIED) null else Leaving.Failed
        }

    /** PLAN 3.1 Remove member as [FirestoreRemoveMember] sends it. */
    override suspend fun removeMember(
        householdId: String,
        target: String,
    ): Removal = auth.currentUser?.uid?.let { removal.remove(it, householdId, target) } ?: Removal.Failed

    /** PLAN 3.1 Transfer ownership as [FirestoreTransferOwnership] sends it. */
    override suspend fun transferOwnership(
        householdId: String,
        newOwner: String,
    ): Transfer = auth.currentUser?.uid?.let { transfer.transfer(it, householdId, newOwner) } ?: Transfer.Failed

    /** PLAN 3.1 Delete household as [FirestoreDeleteHousehold] sends it. */
    override suspend fun deleteHousehold(householdId: String): Deletion =
        auth.currentUser?.uid?.let { deletion.delete(it, householdId) } ?: Deletion.Failed

    private companion object {
        /** The server's time of the write, which the rules compare with `request.time`. */
        val NOW: FieldValue = FieldValue.serverTimestamp()
        const val INVITE_WINDOW = "inviteWindow"
        const val INVITES_IN_WINDOW = "invitesInWindow"
    }
}

internal const val HOUSEHOLDS = "households"
internal const val HOUSEHOLD_ID = "householdId"
internal const val OWNER_UID = "ownerUid"
internal const val INVITES = "invites"

/**
 * The task [call] starts. While a sign-out's `clear()` runs, the session still answers its terminated instance, whose
 * calls throw IllegalStateException (FirestoreSession): the task then fails as a Firestore error. Only the call is
 * guarded, never `await()`: a CancellationException is an IllegalStateException too, and it must go on.
 */
internal fun <T> started(call: () -> Task<T>): Task<T> =
    try {
        call()
    } catch (expected: IllegalStateException) {
        val terminated = FirebaseFirestoreException("terminated", FirebaseFirestoreException.Code.ABORTED, expected)
        Tasks.forException(terminated)
    }
