package dk.bjarkebjarke.tally.data.household

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED
import com.google.firebase.firestore.Source
import com.google.firebase.firestore.TransactionOptions
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.household.HouseholdDoc
import dk.bjarkebjarke.tally.domain.household.HouseholdFacts
import dk.bjarkebjarke.tally.domain.household.HouseholdNameStore
import dk.bjarkebjarke.tally.domain.household.HouseholdStart
import dk.bjarkebjarke.tally.domain.household.HouseholdState
import kotlinx.coroutines.tasks.await

/**
 * [HouseholdStart] over Firestore (M1-187), on [session]'s instance, for the user Firebase Auth has signed in:
 * `users/{uid}`, then the caller's own member path, then the household doc, each from the server as the rules allow
 * (PLAN 3.1 Reads: the own member path in any household; the household doc as a member of the live household, or as
 * the tombstone read while `householdId` points at it), and the users-doc clear, which the rules allow only once the
 * own member doc is gone (M1-08). A read of the live household doc saves its name in [names] (PLAN 3.1 HH-06 household
 * name). Signed out, for another uid, or on the instance a sign-out terminated, it reads nothing and clears nothing.
 */
class FirestoreHouseholdStart(
    private val session: FirestoreSession,
    private val auth: FirebaseAuth,
    private val names: HouseholdNameStore,
) : HouseholdStart {
    /** The app's self-heal (M1-186): on the default Firebase app's Auth, the session's. */
    constructor(session: FirestoreSession, names: HouseholdNameStore) : this(session, FirebaseAuth.getInstance(), names)

    override fun signedInUid(): String? = auth.currentUser?.uid

    /**
     * The member path before the household doc, and a refused member read fails the whole read: the get needs
     * `signedIn()`, so an unverified user's refusal is never taken for a removal, and a removal between the two reads
     * shows as a member doc with a refused household read, which heals nothing until the next start. All three reads
     * go to one instance, so a sign-out that finishes in between fails the rest instead of reading as nobody. A missing
     * `users/{uid}` reads as no household.
     */
    override suspend fun read(uid: String): HouseholdFacts? =
        try {
            if (signedInUid() == uid) facts(uid) else null
        } catch (expected: FirebaseFirestoreException) {
            null
        }

    private suspend fun facts(uid: String): HouseholdFacts? {
        val db = session.firestore()
        val user = started { db.document("users/$uid").get(Source.SERVER) }.await()
        val householdId = user.getString(HOUSEHOLD_ID) ?: return HouseholdFacts.NoHousehold
        val member = started { db.document("$HOUSEHOLDS/$householdId/members/$uid").get(Source.SERVER) }.await()
        return household(db, householdId)?.let { HouseholdFacts.InHousehold(householdId, member.exists(), it) }
    }

    /** The household doc as the caller may read it; null when the read failed or the doc lacks its fields. */
    private suspend fun household(
        db: FirebaseFirestore,
        householdId: String,
    ): HouseholdDoc? =
        try {
            val doc = started { db.document("$HOUSEHOLDS/$householdId").get(Source.SERVER) }.await()
            when (names.remember(householdId, stateOf(doc))) {
                is HouseholdState.Live -> HouseholdDoc.Live
                HouseholdState.Gone -> doc.getString(OWNER_UID)?.let(HouseholdDoc::Tombstone)
                HouseholdState.Failed -> null
            }
        } catch (expected: FirebaseFirestoreException) {
            if (expected.code == PERMISSION_DENIED) HouseholdDoc.Refused else null
        }

    /**
     * A write-only transaction with one attempt, not a plain update: Firestore queues an update offline and sends it
     * later, after the caller timed out and kept the household-name copy, which then outlives the clear. A transaction
     * fails offline instead, and no retry outlives the call.
     */
    override suspend fun clear(uid: String): Boolean {
        if (signedInUid() != uid) return false
        return try {
            val db = session.firestore()
            started {
                val user = db.document("users/$uid")
                db.runTransaction(ONE_ATTEMPT) { it.update(user, HOUSEHOLD_ID, null) }
            }.await()
            true
        } catch (expected: FirebaseFirestoreException) {
            false
        }
    }

    private companion object {
        val ONE_ATTEMPT: TransactionOptions = TransactionOptions.Builder().setMaxAttempts(1).build()
    }
}
