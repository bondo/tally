package dk.bjarkebjarke.tally.data.account

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.household.started
import dk.bjarkebjarke.tally.data.list.PassStep
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import kotlinx.coroutines.tasks.await

/**
 * The AUTH-04 list calls (M2-40), a stub so their emulator tests compile and fail first: the signed-in check and the
 * server query of the lists, then nothing written: false when a list is found, or the check or query failed.
 */
class FirestoreAccountLists internal constructor(
    private val session: FirestoreSession,
    private val auth: FirebaseAuth,
    private val beforePage: suspend (listId: String, itemIds: List<String>) -> Unit,
    private val afterStep: suspend (PassStep) -> Unit,
) {
    suspend fun anonymiseOwnItems(
        uid: String,
        householdId: String,
    ): Boolean = found(uid, "sharedWith", householdId).onEach { beforePage(it, emptyList()) }.isEmpty()

    suspend fun deleteOwnLists(uid: String): Boolean =
        found(uid, "createdBy", uid).onEach { afterStep(PassStep.READ) }.isEmpty()

    private suspend fun found(
        uid: String,
        field: String,
        value: String,
    ): List<String> =
        try {
            started {
                session
                    .firestore()
                    .collection("lists")
                    .whereEqualTo(field, value)
                    .get(Source.SERVER)
            }.await().documents.map { it.id }.takeIf { auth.currentUser?.uid == uid }
        } catch (expected: FirebaseFirestoreException) {
            null
        } ?: listOf("")
}
