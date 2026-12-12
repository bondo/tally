package dk.bjarkebjarke.tally.data.list

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.household.started
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.list.FormerMembers
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.TallyList
import kotlinx.coroutines.tasks.await

/** The lazy anonymise of former members over Firestore (M2-25). Stub: it reads, and writes nothing yet. */
internal class FirestoreFormerMembers(
    private val session: FirestoreSession,
    private val auth: FirebaseAuth,
    private val beforePage: suspend () -> Unit = {},
) {
    suspend fun anonymise(
        list: TallyList,
        items: List<ListItem>,
    ) {
        val uid = auth.currentUser?.uid ?: return
        if (FormerMembers.pages(list, setOf(uid), items).isEmpty()) return
        list.sharedWith?.let { members(it) }
        beforePage()
    }

    private suspend fun members(householdId: String): Set<String>? =
        try {
            started { session.firestore().collection("households/$householdId/members").get(Source.SERVER) }
                .await()
                .documents
                .map { it.id }
                .toSet()
        } catch (expected: FirebaseFirestoreException) {
            null
        }
}
