package dk.bjarkebjarke.tally.data.household

import android.util.Log
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED
import com.google.firebase.firestore.Source
import com.google.firebase.firestore.Transaction
import dk.bjarkebjarke.tally.data.list.unshareLateShares
import dk.bjarkebjarke.tally.data.list.unshareListsOf
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.data.session.change
import dk.bjarkebjarke.tally.data.session.noRoom
import dk.bjarkebjarke.tally.data.session.startedWithRoom
import dk.bjarkebjarke.tally.data.session.transaction
import dk.bjarkebjarke.tally.data.shape.HouseholdPayloads
import dk.bjarkebjarke.tally.data.shape.UserPayloads
import dk.bjarkebjarke.tally.data.shape.toFirestore
import dk.bjarkebjarke.tally.domain.Validation
import dk.bjarkebjarke.tally.domain.household.Deletion
import dk.bjarkebjarke.tally.domain.household.HouseholdNameStore
import dk.bjarkebjarke.tally.domain.household.Households
import dk.bjarkebjarke.tally.domain.household.InviteLookup
import dk.bjarkebjarke.tally.domain.household.InviteResult
import dk.bjarkebjarke.tally.domain.household.Invites
import dk.bjarkebjarke.tally.domain.household.LEAVE_BATCH_INVITES
import dk.bjarkebjarke.tally.domain.household.Leaving
import dk.bjarkebjarke.tally.domain.household.Membership
import dk.bjarkebjarke.tally.domain.household.Removal
import dk.bjarkebjarke.tally.domain.household.Transfer
import dk.bjarkebjarke.tally.domain.household.inviteLookup
import dk.bjarkebjarke.tally.domain.household.leaveRefusal
import dk.bjarkebjarke.tally.domain.household.membershipRefusal
import dk.bjarkebjarke.tally.domain.household.writeTries
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import java.security.SecureRandom
import java.time.Instant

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
    private val counting = FirestoreInviteCount(session, clock)
    private val me get() = auth.currentUser?.uid

    /** The app's household writes (M1-19.3): on the default Firebase app's Auth, the session's. */
    constructor(session: FirestoreSession, names: HouseholdNameStore) : this(session, FirebaseAuth.getInstance(), names)

    /**
     * One transaction over `users/{uid}`: the household under a Firestore auto-id (P3), the caller's owner member doc
     * (P1) with the `displayName` copied from `users/{uid}.name` (P9), and `users/{uid}` set to it (the one-household
     * check), as [membershipRefusal] allows. What the phone has queued is sent first
     * ([FirestoreSession.queuedSent]): the name of the name step can still be on its way (M2-228). A create that is not
     * made logs why (M2-228, #1453): the screen says only that it failed. One whose answer was lost is run again by
     * Firestore (up to 5 times, about 8 s) and finds the user in this very household: it is made (M2-315). A full phone
     * does not ask the server and logs nothing, as the screen says why; a [join], a [leave] and the changes below do
     * not ask it either ([change]).
     */
    override suspend fun create(name: String): Membership {
        if (me == null) Log.w(LOG_TAG, "create household: nobody is signed in")
        return session.change(me, Membership.Failed, Membership.NoRoom) { uid ->
            val db = session.firestore()
            try {
                val household = db.collection(HOUSEHOLDS).document()
                val created = Membership.Member(household.id)
                val unsent: () -> Unit = { Log.w(LOG_TAG, "create household: queued writes not sent") }
                userTransaction(db, uid, unsent) { tx, user ->
                    if (user.stringOrNull(HOUSEHOLD_ID) == household.id) return@userTransaction created
                    val refusal = membershipRefusal(user.stringOrNull(HOUSEHOLD_ID), user.stringOrNull("name"))
                    refusal?.also { Log.w(LOG_TAG, "create household: refused before writing: $it") } ?: run {
                        val displayName = checkNotNull(user.stringOrNull("name"))
                        tx.set(
                            household,
                            HouseholdPayloads.household(uid, Validation.normalizedName(name)).toFirestore(),
                        )
                        tx.set(
                            household.collection("members").document(uid),
                            HouseholdPayloads.ownerMember(displayName).toFirestore(),
                        )
                        tx.update(user.reference, UserPayloads.userHousehold(household.id).toFirestore())
                        created
                    }
                }
            } catch (expected: FirebaseFirestoreException) {
                // The message tells apart what one status covers (a rule's denial, a terminated instance).
                val message =
                    expected.message
                        .orEmpty()
                        .lines()
                        .joinToString(" ")
                        .take(MESSAGE_CHARS)
                Log.w(LOG_TAG, "create household: ${expected.code} $message")
                Membership.Failed
            }
        }
    }

    /**
     * The household's name copied from the server (P2), created now by the caller, expiring as [Invites] says, in one
     * batch with the household update that counts it (PLAN 3.1 Create invite, the invite cap, M2-15): a new window or
     * +1, as [Invites.opensWindow] guesses from the household doc and the phone's clock; a denied guess is tried once
     * with the other shape. When both are denied nothing was written. A full phone does not ask the server.
     */
    override suspend fun createInvite(householdId: String): InviteResult {
        val uid = auth.currentUser?.uid ?: return InviteResult.Failed
        val db = session.firestore()
        return try {
            val asked = session.startedWithRoom { db.document("$HOUSEHOLDS/$householdId").get(Source.SERVER) }
            val household = asked.await()
            names.remember(householdId, stateOf(household)) // a read of the live household doc (HH-06 household name)
            val code = Invites.newCode(householdId, random)
            val expiresAt = Instant.ofEpochMilli(Invites.expiresAt(clock()))
            val fields = HouseholdPayloads.invite(householdId, uid, expiresAt, household.stringOrNull("name"))
            val opens = Invites.opensWindow(household.getTimestamp(INVITE_WINDOW)?.toDate()?.time, clock())
            counting.write(householdId, code, fields, opens)
        } catch (expected: FirebaseFirestoreException) {
            if (expected.noRoom) InviteResult.NoRoom else InviteResult.Failed
        }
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
     * One transaction (PLAN 3.1 Join): the caller's member doc (P1) with `viaInvite` the code and the `displayName`
     * copied from `users/{uid}.name` (P9), the invite's delete (single use), and `users/{uid}` set to its household
     * (the one-household check), as [membershipRefusal] allows. The rules deny it for an expired, used, revoked or
     * never-made invite, one whose creator left, and under a tombstone: then nothing was written. What the phone has
     * queued is sent first, as before a [create]. A user already in the invite's household, with a member doc there,
     * has joined, and nothing is written: Firestore runs a join whose answer was lost again (M2-315). Without that doc
     * the `householdId` is one a removal or a deletion left.
     */
    override suspend fun join(code: String): Membership =
        if (Invites.isWellFormed(code)) {
            session.change(me, Membership.Failed, Membership.NoRoom) { joinBatch(it, code) }
        } else {
            Membership.InviteUnusable
        }

    private suspend fun joinBatch(
        uid: String,
        code: String,
    ): Membership {
        val db = session.firestore()
        val householdId = Invites.householdId(code)
        val joined = Membership.Member(householdId)
        return try {
            userTransaction(db, uid) { tx, user ->
                val current = user.stringOrNull(HOUSEHOLD_ID)
                val member = db.document(memberPath(householdId, uid))
                if (current == householdId && tx.get(member).exists()) return@userTransaction joined
                membershipRefusal(current, user.stringOrNull("name")) ?: run {
                    val displayName = checkNotNull(user.stringOrNull("name"))
                    tx.set(member, HouseholdPayloads.joinMember(displayName, code).toFirestore())
                    tx.delete(db.document("$INVITES/$code"))
                    tx.update(user.reference, UserPayloads.userHousehold(householdId).toFirestore())
                    joined
                }
            }
        } catch (expected: FirebaseFirestoreException) {
            if (expected.code == PERMISSION_DENIED) Membership.InviteUnusable else Membership.Failed
        }
    }

    private suspend fun userTransaction(
        db: FirebaseFirestore,
        uid: String,
        onUnsent: () -> Unit = {},
        write: (Transaction, DocumentSnapshot) -> Membership,
    ): Membership =
        if (session.queuedSent()) {
            serverTransaction(db, uid) { tx -> write(tx, tx.get(db.document("users/$uid"))) }
        } else {
            onUnsent()
            Membership.Failed
        }

    /**
     * PLAN 3.1 Leave, in [writeTries]: a denied write re-reads the household and the invites and tries again. Once
     * left, the household-name copy is deleted; one that could not be stays a copy of a household the user is no longer
     * in, which no HH-06 state shows (their `householdId` is null). Then the leaver's lists are unshared once more
     * ([unshareLateShares]); the outcome stays [Leaving.Left] when that fails.
     *
     * The unshares and the batch are of the membership read first ([notJoinedAgain], M2-156.1.1): a phone that lost the
     * connection undoes no rejoin, new household or share made on another device. It ends [Leaving.Failed], also when
     * the batch landed and only its answer was lost (the users-doc listener shows it). They go past the write queue, so
     * what it holds is sent first ([FirestoreSession.queuedSent]): after the Leave the rules deny a change to
     * another's list. The free space is looked at before all that, so a full phone unshares nothing (M2-372.1.2.1).
     */
    override suspend fun leave(householdId: String): Leaving =
        session.change(me, Leaving.Failed, Leaving.NoRoom) { uid ->
            val db = session.firestore()
            try {
                val member = started { db.document(memberPath(householdId, uid)).get(Source.SERVER) }.await()
                val meant = notJoinedAgain(uid, householdId, member)
                val sent = session.queuedSent()
                val outcome =
                    writeTries(Leaving.Failed) { if (sent) leaveOnce(uid, householdId, meant) else Leaving.Failed }
                if (outcome == Leaving.Left) {
                    names.delete()
                    unshareLateShares(db, uid, householdId, meant)
                }
                outcome
            } catch (expected: FirebaseFirestoreException) {
                Leaving.Failed
            }
        }

    /**
     * One try, as [leaveRefusal] allows it; null when a write was denied, to be tried again. The caller's invites
     * to [householdId] (the plain member's query, PLAN 3.1 Query invites), those beyond [LEAVE_BATCH_INVITES]
     * deleted first in pages, then one batch (ADR 0002 (e)), sent as a transaction that is never queued
     * ([sendIfStillMeant]): the own member doc, the rest of the invites and the users-doc clear, which the rules allow
     * once the member doc is gone after the batch (M1-08). The leaver's lists are unshared before all that
     * ([unshareListsOf]), so an interrupted Leave leaves no list shared but one being deleted (M2-173.1).
     */
    private suspend fun leaveOnce(
        uid: String,
        householdId: String,
        meant: StillMeant,
    ): Leaving? =
        leaveRefusal(householdForWrite(session, names, householdId), uid) ?: try {
            val db = session.firestore()
            unshareListsOf(db, uid, householdId, meant)
            val inBatch = session.deleteInvitesBeyond(db, householdId, uid, LEAVE_BATCH_INVITES)
            val user = db.document("users/$uid")
            val deleted = inBatch.map { db.document("$INVITES/$it") } + db.document(memberPath(householdId, uid))
            sendIfStillMeant(db, meant) { transaction ->
                deleted.forEach(transaction::delete)
                transaction.update(user, UserPayloads.userHousehold(null).toFirestore())
            }
            cacheFromServer(user)
            Leaving.Left
        } catch (expected: FirebaseFirestoreException) {
            when {
                expected.code == PERMISSION_DENIED -> null
                expected.noRoom -> Leaving.NoRoom
                else -> Leaving.Failed
            }
        }

    /** PLAN 3.1 Remove member as [FirestoreRemoveMember] sends it. */
    override suspend fun removeMember(
        householdId: String,
        target: String,
    ): Removal = session.change(me, Removal.Failed, Removal.NoRoom) { removal.remove(it, householdId, target) }

    /** PLAN 3.1 Transfer ownership as [FirestoreTransferOwnership] sends it. */
    override suspend fun transferOwnership(
        householdId: String,
        newOwner: String,
    ): Transfer = session.change(me, Transfer.Failed, Transfer.NoRoom) { transfer.transfer(it, householdId, newOwner) }

    /** PLAN 3.1 Delete household as [FirestoreDeleteHousehold] sends it. */
    override suspend fun deleteHousehold(householdId: String): Deletion =
        session.change(me, Deletion.Failed, Deletion.NoRoom) { deletion.delete(it, householdId) }
}

private const val MESSAGE_CHARS = 200
internal const val QUEUED_MS = 5_000L

/**
 * Whether what the phone has queued reached the server within [QUEUED_MS], before a write that goes past the queue:
 * false with no connection and something queued.
 */
internal suspend fun FirestoreSession.queuedSent(): Boolean =
    withTimeoutOrNull(QUEUED_MS) { awaitPendingWrites() } ?: false

internal const val INVITE_WINDOW = "inviteWindow"
internal const val INVITES_IN_WINDOW = "invitesInWindow"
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

/**
 * [body] as a transaction that reads `users/{uid}`, so a write to that doc between the read and the commit (the same
 * user's rename or join on another phone, P9) makes Firestore run it again (M1-39.5, #604). A transaction's calls reach
 * the server whatever `disableNetwork` says and retry about 8 s on no connection, so a server read of the doc comes
 * first: it fails at once offline. A transaction's writes skip the phone's cache, so the doc is read from the server
 * again after the commit, which puts it in the cache before the caller goes on (a share right after a create reads
 * `householdId` from there); that read failing leaves the committed write as it is.
 */
internal suspend fun <T> serverTransaction(
    db: FirebaseFirestore,
    uid: String,
    body: (Transaction) -> T,
): T {
    val user = db.document("users/$uid")
    started { user.get(Source.SERVER) }.await()
    val result = started { db.transaction(body = body) }.await()
    cacheFromServer(user)
    return result
}

/** [doc] read again after a transaction that wrote it, into the phone's cache unless an open listener answers. */
internal suspend fun cacheFromServer(doc: DocumentReference) {
    try {
        started { doc.get(Source.SERVER) }.await()
    } catch (expected: FirebaseFirestoreException) {
        // committed; the listener brings the cache up to date once the server answers
    }
}
