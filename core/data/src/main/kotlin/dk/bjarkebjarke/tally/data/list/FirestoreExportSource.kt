package dk.bjarkebjarke.tally.data.list

import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.export.ExportRead
import dk.bjarkebjarke.tally.domain.export.ExportSource
import dk.bjarkebjarke.tally.domain.export.ExportedList
import dk.bjarkebjarke.tally.domain.household.CurrentMembership
import dk.bjarkebjarke.tally.domain.list.ListOverview
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.tasks.await

/**
 * [ExportSource] over Firestore (M2-28, M2.md L17): the overview's two queries (own lists, and the household's while in
 * one), then each list's items, all with `Source.SERVER`, so the file never holds a stale copy. One read per returned
 * document plus the rules' reads, as [dk.bjarkebjarke.tally.domain.list.ReadEstimate.export] counts. A list being
 * deleted is left out. Any failure, offline included, is [ExportRead.Failed]: no partial file.
 */
class FirestoreExportSource(
    private val session: FirestoreSession,
    private val membership: CurrentMembership,
) : ExportSource {
    constructor(session: FirestoreSession) : this(session, FirestoreCurrentMembership(session))

    override suspend fun read(): ExportRead =
        try {
            val user = membership.current().first()
            if (user == null) {
                ExportRead.Failed
            } else {
                val lists = session.firestore().collection(LISTS)
                val own = lists.whereEqualTo("createdBy", user.uid).get(Source.SERVER).await()
                val shared =
                    user.householdId?.let { lists.whereEqualTo("sharedWith", it).get(Source.SERVER).await() }
                val visible =
                    ListOverview.visible(
                        own.documents.mapNotNull(ListDocs::toList),
                        shared?.documents?.mapNotNull(ListDocs::toList).orEmpty(),
                    )
                ExportRead.Lists(
                    visible.map { list ->
                        val items =
                            lists
                                .document(list.id)
                                .collection("items")
                                .get(Source.SERVER)
                                .await()
                        ExportedList(list, items.documents.mapNotNull(::item))
                    },
                )
            }
        } catch (expected: FirebaseFirestoreException) {
            ExportRead.Failed
        } catch (expected: IllegalStateException) {
            ExportRead.Failed // the instance a sign-out terminated
        }

    private companion object {
        const val LISTS = "lists"
    }
}
