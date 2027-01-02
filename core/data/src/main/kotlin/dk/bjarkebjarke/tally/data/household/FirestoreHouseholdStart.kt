package dk.bjarkebjarke.tally.data.household

import com.google.android.gms.tasks.Task
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED
import com.google.firebase.firestore.Source
import com.google.firebase.firestore.Transaction
import com.google.firebase.firestore.TransactionOptions
import dk.bjarkebjarke.tally.data.list.unshareListsInTries
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.data.session.startedWithRoom
import dk.bjarkebjarke.tally.data.session.transaction
import dk.bjarkebjarke.tally.data.shape.UserPayloads
import dk.bjarkebjarke.tally.data.shape.toFirestore
import dk.bjarkebjarke.tally.domain.household.HouseholdDoc
import dk.bjarkebjarke.tally.domain.household.HouseholdFacts
import dk.bjarkebjarke.tally.domain.household.HouseholdNameStore
import dk.bjarkebjarke.tally.domain.household.HouseholdStart
import dk.bjarkebjarke.tally.domain.household.HouseholdState
import dk.bjarkebjarke.tally.domain.household.looksRemoved
import dk.bjarkebjarke.tally.domain.household.pastTheListener
import dk.bjarkebjarke.tally.domain.list.FreeSpace
import dk.bjarkebjarke.tally.trace.SectionTracer
import dk.bjarkebjarke.tally.trace.section
import kotlinx.coroutines.tasks.await

/**
 * [HouseholdStart] over Firestore (M1-187), on [session]'s instance, for the user Firebase Auth has signed in:
 * `users/{uid}`, then the caller's own member path, then the household doc, each from the server as the rules allow
 * (PLAN 3.1 Reads: the own member path in any household; the household doc as a member of the live household, or as the
 * tombstone read while `householdId` points at it), the delete of the caller's own member doc (P6 under a tombstone,
 * M1-31.1), the owner's delete of leftover removed markers (M1-31.3.1), the tombstone owner's cleanup (M1-31.5), the
 * unshare of the caller's own lists (M2-22) and the users-doc clear, which the rules allow only once the own member doc
 * is gone (M1-08). A read of the live household doc saves its name in [names] (PLAN 3.1 HH-06 household name). Signed
 * out, for another uid, or on the instance a sign-out terminated, it reads nothing and writes nothing.
 */
class FirestoreHouseholdStart(
    private val session: FirestoreSession,
    private val auth: FirebaseAuth,
    private val names: HouseholdNameStore,
    private val tracer: SectionTracer,
) : HouseholdStart {
    /** The app's self-heal (M1-186): on the default Firebase app's Auth, the session's. */
    constructor(session: FirestoreSession, names: HouseholdNameStore, tracer: SectionTracer) :
        this(session, FirebaseAuth.getInstance(), names, tracer)

    override fun signedInUid(): String? = auth.currentUser?.uid

    /**
     * The member path before the household doc, and a refused member read fails the whole read: the get needs
     * `signedIn()`, so an unverified user's refusal is never taken for a removal, and a removal between the two reads
     * shows as a member doc with a refused household read, which heals nothing until the next check. What looks like
     * a removal reads `users/{uid}` once more ([pastTheListener]). All reads
     * go to one instance, so a sign-out that finishes in between fails the rest instead of reading as nobody. A missing
     * `users/{uid}` reads as no household. Before each read the phone must have room, as Firestore stores what a get
     * answers (M2-372.3.1): without it the read fails as offline, for Delete account too, and a later check reads
     * again.
     */
    override suspend fun read(uid: String): HouseholdFacts? =
        try {
            if (signedInUid() == uid) FactsReader(session, names).facts(uid) else null
        } catch (expected: FirebaseFirestoreException) {
            null
        }

    override suspend fun clear(uid: String): Boolean =
        write(
            uid,
            "users/$uid",
        ) { transaction, user -> transaction.update(user, UserPayloads.userHousehold(null).toFirestore()) }

    override suspend fun deleteOwnMember(
        uid: String,
        householdId: String,
    ): Boolean =
        write(uid, "$HOUSEHOLDS/$householdId/members/$uid") { transaction, member -> transaction.delete(member) }

    /**
     * The caller's own invites of the tombstone [householdId], listed from the server on `householdId` and `createdBy`
     * (the creator's leftovers rule under a tombstone, M1-35.2; needs no member doc), open and expired alike, deleted
     * in pages ([deletePaged]); the caller's other households' invites are not matched.
     */
    override suspend fun deleteOwnInvites(
        uid: String,
        householdId: String,
    ): Boolean =
        tracer.section("selfHeal:invites") {
            writesAs(uid) { db ->
                session.deletePaged(db) {
                    db.collection(INVITES).whereEqualTo(HOUSEHOLD_ID, householdId).whereEqualTo(CREATED_BY, uid)
                }
            }
        }

    /**
     * The markers listed from the server, which only the owner may (PLAN 3.1 Remove member), each removed member's
     * lists unshared and then the marker deleted ([finishRemoval], M2-23); the others still run when one fails. Plain
     * batches, not transactions: a delete queued when the connection drops lands later and deletes what is already
     * gone or, after a new removal of the same person, comes before that removal's marker write (one instance sends in
     * order).
     */
    override suspend fun deleteRemovedMarkers(
        uid: String,
        householdId: String,
    ): Boolean =
        tracer.section("selfHeal:markers") {
            if (signedInUid() != uid) return@section false
            try {
                val db = session.firestore()
                val path = "$HOUSEHOLDS/$householdId/$REMOVED"
                val markers = session.startedWithRoom { db.collection(path).get(Source.SERVER) }.await()
                markers.documents.map { session.finishRemoval(householdId, it.id, db) }.all { it }
            } catch (expected: FirebaseFirestoreException) {
                false
            }
        }

    /**
     * The tombstone's cleanup as Delete household sends it ([cleanUpTombstone]), which only its owner may (PLAN 3.1
     * Delete household); the clear after it is [clear].
     */
    override suspend fun cleanUpDeleted(
        uid: String,
        householdId: String,
    ): Boolean = writesAs(uid) { db -> session.cleanUpTombstone(db, householdId) }

    /** The caller's own lists shared with [householdId], unshared in pages that are never queued (M2-156.1). */
    override suspend fun unshareOwnLists(
        uid: String,
        householdId: String,
    ): Boolean = writesAs(uid) { db -> unshareListsInTries(db, uid, householdId) }

    /**
     * [uid] is signed in and the phone has room for what a write leaves on it (M2-372.1.2): without it the write is
     * left for a later start, as one that failed, and nobody is told.
     */
    private fun mayWrite(uid: String): Boolean = signedInUid() == uid && FreeSpace.enough(session.freeSpace())

    /** [writes] for the signed-in [uid] only; false when one failed. */
    private suspend fun writesAs(
        uid: String,
        writes: suspend (FirebaseFirestore) -> Unit,
    ): Boolean {
        if (!mayWrite(uid)) return false
        return try {
            writes(session.firestore())
            true
        } catch (expected: FirebaseFirestoreException) {
            false
        }
    }

    /**
     * [change] to the doc at [path] as a write-only transaction with one attempt, for the signed-in [uid] only, not as
     * a plain write: Firestore queues a write offline and sends it later, after the caller timed out and kept the
     * household-name copy, which then outlives the clear (or a delete lands after the self-heal gave up). A transaction
     * fails offline instead and is not run again; a call still on its way can arrive after the self-heal gave up.
     */
    private suspend fun write(
        uid: String,
        path: String,
        change: (Transaction, DocumentReference) -> Unit,
    ): Boolean {
        if (!mayWrite(uid)) return false
        return try {
            val db = session.firestore()
            started {
                val doc = db.document(path) // on the caller's thread, inside started (a terminated instance throws)
                db.transaction(ONE_ATTEMPT) { change(it, doc) }
            }.await()
            true
        } catch (expected: FirebaseFirestoreException) {
            false
        }
    }
}

/** Ends [FactsReader]'s read of `users/{uid}` without a commit; not a Firestore error, so it is not run again. */
private class ReadOnly : RuntimeException()

/** The self-heal's transactions: Firestore does not run one again; a call gRPC still holds can arrive later. */
internal val ONE_ATTEMPT: TransactionOptions = TransactionOptions.Builder().setMaxAttempts(1).build()

/** The reads of [FirestoreHouseholdStart.read], on [session]'s instance. */
private class FactsReader(
    private val session: FirestoreSession,
    private val names: HouseholdNameStore,
) {
    /** One read's answer; on a full phone it fails and is not made ([startedWithRoom], M2-372.3.1). */
    private suspend fun <T> asked(read: () -> Task<T>): T = session.startedWithRoom(read).await()

    suspend fun facts(uid: String): HouseholdFacts? {
        val db = session.firestore()
        val user = asked { db.document("users/$uid").get(Source.SERVER) }
        val householdId = user.stringOrNull(HOUSEHOLD_ID) ?: return HouseholdFacts.NoHousehold
        val member = asked { db.document("$HOUSEHOLDS/$householdId/members/$uid").get(Source.SERVER) }
        val household = household(db, householdId, member.exists())
        val facts = household?.let { HouseholdFacts.InHousehold(householdId, member.exists(), it) }
        return facts?.let { if (it.looksRemoved) pastTheListener(it, householdIdNow(db, uid)) else it }
    }

    /**
     * The household in `users/{uid}` as the server has it, past any open listener, for [pastTheListener]. A transaction
     * that only reads and ends itself before its commit, which is one round trip less inside the read's time limit:
     * with a listener on the doc a real removal is shown up to a round trip of about 1.6 s (1.2 s with the commit).
     * Read after the refused household, so a clear between the two reads cannot look like a removal.
     */
    private suspend fun householdIdNow(
        db: FirebaseFirestore,
        uid: String,
    ): String? {
        var householdId: String? = null
        try {
            asked {
                val path = db.document("users/$uid")
                db.transaction<Unit> {
                    householdId = it.get(path).stringOrNull(HOUSEHOLD_ID)
                    throw ReadOnly()
                }
            }
        } catch (expected: ReadOnly) {
            return householdId
        }
        error("a transaction that throws cannot succeed")
    }

    /**
     * The household doc as the caller may read it; null when the read failed or the doc lacks its fields. Without the
     * [ownMemberDoc] in a transaction, which goes to the server: a `get()` is answered by an open screen's listener,
     * which can keep showing a removed member the live household (R2-02). A member's start keeps the one round trip.
     */
    private suspend fun household(
        db: FirebaseFirestore,
        householdId: String,
        ownMemberDoc: Boolean,
    ): HouseholdDoc? =
        try {
            val path = db.document("$HOUSEHOLDS/$householdId")
            val doc = asked { if (ownMemberDoc) path.get(Source.SERVER) else db.transaction { it.get(path) } }
            when (val state = names.remember(householdId, stateOf(doc))) {
                is HouseholdState.Live -> HouseholdDoc.Live(state.ownerUid)
                HouseholdState.Gone -> doc.stringOrNull(OWNER_UID)?.let(HouseholdDoc::Tombstone)
                HouseholdState.Failed -> null
            }
        } catch (expected: FirebaseFirestoreException) {
            if (expected.code == PERMISSION_DENIED) HouseholdDoc.Refused else null
        }
}
