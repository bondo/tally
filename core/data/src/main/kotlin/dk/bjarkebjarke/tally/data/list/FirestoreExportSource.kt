package dk.bjarkebjarke.tally.data.list

import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.export.ExportRead
import dk.bjarkebjarke.tally.domain.export.ExportSource
import dk.bjarkebjarke.tally.domain.export.ExportedList
import dk.bjarkebjarke.tally.domain.household.CurrentMembership
import dk.bjarkebjarke.tally.domain.list.ItemOrder
import dk.bjarkebjarke.tally.domain.list.ListOverview
import dk.bjarkebjarke.tally.domain.list.TallyList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.tasks.await

/**
 * [ExportSource] over Firestore (M2-28, M2.md L17): the overview's two queries (own lists, and the household's while in
 * one), then each list's items and, for a list in My order, its order document (M2.md K18), all with `Source.SERVER`,
 * so the file never holds a stale copy. One read per returned document plus the rules' reads. About what
 * `ReadEstimate.export` (core/domain tests) counts: the two overview queries also bill an empty answer, their rules
 * reads, and a list shared with the household twice. A list being deleted is left out. Any failure, offline included,
 * is [ExportRead.Failed]: no partial file.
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
                // The lists' items are independent reads: one round trip at a time would make 30 lists 30 waits.
                ExportRead.Lists(
                    coroutineScope {
                        visible.map { list -> async { exported(list, lists.document(list.id)) } }.awaitAll()
                    },
                )
            }
        } catch (cancelled: CancellationException) {
            throw cancelled // the user left while the read ran; it is not a failed read
        } catch (expected: FirebaseFirestoreException) {
            ExportRead.Failed
        } catch (expected: IllegalStateException) {
            ExportRead.Failed // the instance a sign-out terminated
        }

    /** [list] with its items and, in My order, its order; without the document it is in today's order (M2.md K13). */
    private suspend fun exported(
        list: TallyList,
        document: DocumentReference,
    ): ExportedList {
        val order = if (list.sort == ItemOrder.HAND) handOrderDoc(document).get(Source.SERVER) else null
        val items = document.collection("items").get(Source.SERVER).await()
        val hand = order?.await()?.data?.let(::handOrder)
        return ExportedList(list, items.documents.mapNotNull(::item), hand, unconfirmed(items))
    }

    private companion object {
        const val LISTS = "lists"
    }
}
