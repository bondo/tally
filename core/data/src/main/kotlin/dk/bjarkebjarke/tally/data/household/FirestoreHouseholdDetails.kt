package dk.bjarkebjarke.tally.data.household

import com.google.android.gms.tasks.Task
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.EventListener
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.QuerySnapshot
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.data.session.listening
import dk.bjarkebjarke.tally.data.session.noRoom
import dk.bjarkebjarke.tally.data.session.snapshots
import dk.bjarkebjarke.tally.data.session.startedWithRoom
import dk.bjarkebjarke.tally.domain.household.HouseholdDetails
import dk.bjarkebjarke.tally.domain.household.HouseholdMember
import dk.bjarkebjarke.tally.domain.household.HouseholdNameCopy
import dk.bjarkebjarke.tally.domain.household.HouseholdNameStore
import dk.bjarkebjarke.tally.domain.household.HouseholdState
import dk.bjarkebjarke.tally.domain.household.Invites
import dk.bjarkebjarke.tally.domain.household.OpenInvite
import dk.bjarkebjarke.tally.domain.household.Revoking
import dk.bjarkebjarke.tally.domain.household.householdState
import dk.bjarkebjarke.tally.domain.household.splitAtExpiry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.filterNot
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import java.time.Instant

/**
 * [HouseholdDetails] over Firestore (M1-101): the reads of PLAN 3.1 Reads (M1-83's rules), the revoke and the expired
 * cleanup (M1-12's Query and Delete invite), for the user Firebase Auth has signed in, on [session]'s instance. Every
 * read of the live household doc saves its name in [names] (PLAN 3.1 HH-06 household name).
 */
class FirestoreHouseholdDetails(
    private val session: FirestoreSession,
    private val auth: FirebaseAuth,
    private val names: HouseholdNameStore,
    private val clock: () -> Long = System::currentTimeMillis,
) : HouseholdDetails {
    /** The app's household reads (M1-19.3): on the default Firebase app's Auth, the session's. */
    constructor(session: FirestoreSession, names: HouseholdNameStore) : this(session, FirebaseAuth.getInstance(), names)

    override fun household(householdId: String): Flow<HouseholdState> =
        listen({ householdDoc(householdId).get(Source.CACHE) }) { householdDoc(householdId).addSnapshotListener(it) }
            .filterNot { !it.exists() && it.metadata.isFromCache } // nothing cached yet: wait for the server
            .map { names.remember(householdId, stateOf(it)) }
            .catch { error ->
                if (error !is FirebaseFirestoreException) throw error
                emit(if (error.code == PERMISSION_DENIED) HouseholdState.Gone else HouseholdState.Failed)
            }

    override fun members(householdId: String): Flow<List<HouseholdMember>?> =
        listen({ membersOf(householdId).get(Source.CACHE) }) { membersOf(householdId).addSnapshotListener(it) }
            .filterNot { it.isEmpty && it.metadata.isFromCache } // a live household has a member: the caller
            .map<QuerySnapshot, List<HouseholdMember>?> { snapshot ->
                snapshot.documents.mapNotNull { doc ->
                    val joined =
                        doc
                            .getTimestamp(
                                "joinedAt",
                            )?.let { Instant.ofEpochSecond(it.seconds, it.nanoseconds.toLong()) }
                    doc.getString("displayName")?.let { HouseholdMember(doc.id, it, joined) }
                }
            }.catch { error -> if (error is FirebaseFirestoreException) emit(null) else throw error }

    /**
     * The household doc from the server tells owner from member: the owner's query is on `householdId` alone, a plain
     * member's also on `createdBy`, as the rules allow (PLAN 3.1 Query invites, #280). Equality filters only, so no
     * composite index (P5). Each expired one is deleted by the creator's or the owner's path of Delete invite, so the
     * phone's clock decides; one whose delete fails, for want of room on the phone too, stays for the next opening.
     * Before each read the phone must have room, as Firestore stores what it reads: else it fails (M2-372.3.1).
     */
    override suspend fun openInvites(householdId: String): List<OpenInvite>? {
        val uid = auth.currentUser?.uid ?: return null
        return try {
            val path = "$HOUSEHOLDS/$householdId"
            val doc = session.startedWithRoom { session.firestore().document(path).get(Source.SERVER) }.await()
            val household = names.remember(householdId, stateOf(doc)) as? HouseholdState.Live
            household?.let { cleanedUp(householdId, uid, owner = it.ownerUid == uid) }
        } catch (expected: FirebaseFirestoreException) {
            null
        }
    }

    /** The invites the caller may list, the expired ones deleted: the open ones. */
    private suspend fun cleanedUp(
        householdId: String,
        uid: String,
        owner: Boolean,
    ): List<OpenInvite> {
        val query =
            session.startedWithRoom {
                val all = session.firestore().collection(INVITES).whereEqualTo(HOUSEHOLD_ID, householdId)
                (if (owner) all else all.whereEqualTo(CREATED_BY, uid)).get(Source.SERVER)
            }
        val (open, expired) = splitAtExpiry(query.await().documents.mapNotNull(::openInvite), clock())
        expired.forEach { revokeInvite(it.code) }
        return open
    }

    override suspend fun revokeInvite(code: String): Revoking {
        if (!Invites.isWellFormed(code) || auth.currentUser == null) return Revoking.Failed
        return try {
            session.startedWithRoom { session.firestore().document("$INVITES/$code").delete() }.await()
            Revoking.Revoked
        } catch (expected: FirebaseFirestoreException) {
            if (expected.noRoom) Revoking.NoRoom else Revoking.Failed
        }
    }

    /** [register]'s snapshots on [session]'s instance; signed out, it ends as [snapshots] does with no listener. */
    private fun <S : Any> listen(
        read: FirebaseFirestore.() -> Task<S>,
        register: FirebaseFirestore.(EventListener<S>) -> ListenerRegistration,
    ): Flow<S> {
        val db = { auth.currentUser?.let { session.firestore() } }
        return session.listening({ db()?.read() }) { db()?.register(it) }
    }
}

private fun openInvite(invite: DocumentSnapshot): OpenInvite? {
    val createdBy = invite.getString(CREATED_BY)
    val expiresAt = invite.getTimestamp("expiresAt")?.toDate()?.time
    return if (createdBy == null || expiresAt == null) null else OpenInvite(invite.id, createdBy, expiresAt)
}

internal const val CREATED_BY = "createdBy"

internal fun stateOf(household: DocumentSnapshot) =
    householdState(
        household.booleanOrNull("deleted"),
        household.stringOrNull("name"),
        household.stringOrNull(OWNER_UID),
    )

/** [state], after saving the name copy when it is live, which replaces a copy of another household. */
internal suspend fun HouseholdNameStore.remember(
    householdId: String,
    state: HouseholdState,
): HouseholdState {
    if (state is HouseholdState.Live) save(HouseholdNameCopy(householdId, state.name))
    return state
}
