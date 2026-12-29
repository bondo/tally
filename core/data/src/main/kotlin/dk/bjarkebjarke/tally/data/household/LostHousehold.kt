package dk.bjarkebjarke.tally.data.household

import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.EventListener
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.MetadataChanges.INCLUDE
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.data.session.leftWithRoom
import dk.bjarkebjarke.tally.data.session.snapshots
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge

/** The household doc and its members, as [FirestoreHouseholdDetails] and [lostHousehold] both listen to them. */
internal fun FirebaseFirestore.householdDoc(householdId: String): DocumentReference =
    document("$HOUSEHOLDS/$householdId")

internal fun FirebaseFirestore.membersOf(householdId: String): CollectionReference =
    collection("$HOUSEHOLDS/$householdId/members")

/**
 * Tells, online, that [uid] is no longer in [householdId] (M2-225, #790): the household is deleted, which its doc
 * tells before the cleanup, or the member doc is gone, which only the members query tells. The server refuses a
 * listener then, or first sends what changed; the phone's copy of the members says nothing, as it may hold only some of
 * them. Any other failure is no answer, and ends that listener. The client sends one listen per query however many
 * listeners it has, so beside the open list's names, which come from the same two, this reads nothing more (PLAN 3.3).
 */
internal fun FirestoreSession.lostHousehold(
    householdId: String,
    uid: String,
): Flow<Unit> =
    merge(
        lost({ it.booleanOrNull("deleted") == true }) {
            householdDoc(householdId).addSnapshotListener(INCLUDE, it)
        },
        lost({ !it.metadata.isFromCache && it.documents.none { member -> member.id == uid } }) {
            membersOf(householdId).addSnapshotListener(INCLUDE, it)
        },
    )

/** Tells when a snapshot of [register]'s listener [says] so, or the rules refuse it. */
private fun <S : Any> FirestoreSession.lost(
    says: (S) -> Boolean,
    register: FirebaseFirestore.(EventListener<S>) -> ListenerRegistration,
): Flow<Unit> =
    snapshots { firestore().register(it).leftWithRoom(this) }
        .filter(says)
        .map {}
        .catch { error ->
            if (error !is FirebaseFirestoreException) throw error
            if (error.code == PERMISSION_DENIED) emit(Unit)
        }
