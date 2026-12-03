package dk.bjarkebjarke.tally.data.household

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.household.HouseholdDoc
import dk.bjarkebjarke.tally.domain.household.HouseholdFacts
import dk.bjarkebjarke.tally.domain.household.HouseholdNameStore
import dk.bjarkebjarke.tally.domain.household.HouseholdStart
import dk.bjarkebjarke.tally.domain.household.HouseholdState
import kotlinx.coroutines.tasks.await

/**
 * [HouseholdStart] over Firestore (M1-102), on [session]'s instance: `users/{uid}`, then the caller's own member path
 * and the household doc, read from the server as the rules allow (PLAN 3.1 Reads: the own member path in any household;
 * the household doc as a member of the live household, or as the tombstone read while `householdId` points at it), and
 * the clear (M1-08: only once the own member doc is gone). A read of the live household doc saves its name in [names]
 * (PLAN 3.1 HH-06 household name).
 */
class FirestoreHouseholdStart(
    private val session: FirestoreSession,
    private val auth: FirebaseAuth,
    private val names: HouseholdNameStore,
) : HouseholdStart {
    override fun signedInUid(): String? = auth.currentUser?.uid

    /** The member path first: a removal between the two reads then shows as a refused read with a member doc. */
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
        return household(householdId)?.let { HouseholdFacts.InHousehold(householdId, member.exists(), it) }
    }

    private suspend fun household(householdId: String): HouseholdDoc? =
        try {
            val doc = started { session.firestore().document("$HOUSEHOLDS/$householdId").get(Source.SERVER) }.await()
            when (names.remember(householdId, stateOf(doc))) {
                is HouseholdState.Live -> HouseholdDoc.Live
                HouseholdState.Gone -> doc.getString("ownerUid")?.let(HouseholdDoc::Tombstone)
                HouseholdState.Failed -> null
            }
        } catch (expected: FirebaseFirestoreException) {
            if (expected.code == PERMISSION_DENIED) HouseholdDoc.Refused else null
        }

    override suspend fun clear(uid: String): Boolean {
        if (signedInUid() != uid) return false
        return try {
            started { session.firestore().document("users/$uid").update(HOUSEHOLD_ID, null) }.await()
            true
        } catch (expected: FirebaseFirestoreException) {
            false
        }
    }
}
