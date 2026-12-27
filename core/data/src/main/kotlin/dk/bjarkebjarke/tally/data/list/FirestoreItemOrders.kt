package dk.bjarkebjarke.tally.data.list

import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.DocumentSnapshot.ServerTimestampBehavior
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.ListenSource
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.data.session.snapshots
import dk.bjarkebjarke.tally.domain.list.ItemOrder
import dk.bjarkebjarke.tally.domain.list.ItemOrders
import dk.bjarkebjarke.tally.domain.list.OpenOrder
import dk.bjarkebjarke.tally.domain.list.OrderChoice
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.onStart

/**
 * [ItemOrders] over Firestore (M2-270.5.1, M2.md K13). The list's `sort` comes from the phone's copy of the list doc,
 * so it costs no read; while it is HAND, the order document has a listener of its own, kept and followed as the open
 * list's other two ([followed], [UnansweredListens], L19).
 */
class FirestoreItemOrders(
    private val session: FirestoreSession,
) : ItemOrders {
    @OptIn(ExperimentalCoroutinesApi::class)
    override fun open(listId: String): Flow<OpenOrder> =
        flow<OpenOrder> {
            val local = UnsentSince(listId)
            snapshots<DocumentSnapshot>(seen = { local.seen(it.metadata.hasPendingWrites()) }) {
                listenTo(session.list(listId), ListenSource.CACHE, it)
            }.mapNotNull { ListDocs.toList(it)?.sort }
                .distinctUntilChanged()
                .flatMapLatest { sort ->
                    if (sort == ItemOrder.HAND) byHand(listId, local) else flowOf(OpenOrder.Today)
                }.let { emitAll(it) }
        }.catch { error ->
            if (error !is FirebaseFirestoreException) throw error // the list's own listeners tell of a list lost
        }

    override suspend fun choose(
        listId: String,
        order: ItemOrder,
    ): OrderChoice = OrderChoice.Failed

    private fun byHand(
        listId: String,
        local: UnsentSince,
    ): Flow<OpenOrder> {
        val doc = session.list(listId).collection("order").document("hand")
        return session
            .followed(orderKey(listId), DocumentSnapshot::getMetadata, local) { source, listener ->
                listenTo(doc, source, listener)
            }.map(::openOrder)
            .catch { error ->
                if (error !is FirebaseFirestoreException) throw error
                emit(OpenOrder.NoDocument)
            }.onStart { emit(OpenOrder.Loading) }
    }

    /**
     * A server listener tells of a doc that is not there only once the server answered, or when offline. A pending
     * `startedAt` is of no use here, so no estimate is asked for.
     */
    private fun openOrder(doc: DocumentSnapshot): OpenOrder =
        doc.getData(ServerTimestampBehavior.NONE)?.let { OpenOrder.ByHand(handOrder(it)) } ?: OpenOrder.NoDocument
}
