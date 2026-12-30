package dk.bjarkebjarke.tally.data.list

import com.google.android.gms.tasks.Task
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.DocumentSnapshot.ServerTimestampBehavior
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.ListenSource
import com.google.firebase.firestore.QuerySnapshot
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.household.started
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.data.session.hasRoom
import dk.bjarkebjarke.tally.data.session.listening
import dk.bjarkebjarke.tally.data.session.roomToListen
import dk.bjarkebjarke.tally.data.session.snapshots
import dk.bjarkebjarke.tally.data.shape.ListPayloads
import dk.bjarkebjarke.tally.data.shape.OrderPayloads
import dk.bjarkebjarke.tally.data.shape.toFirestore
import dk.bjarkebjarke.tally.domain.list.HandMove
import dk.bjarkebjarke.tally.domain.list.ItemOrder
import dk.bjarkebjarke.tally.domain.list.ItemOrders
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.OpenOrder
import dk.bjarkebjarke.tally.domain.list.OrderChoice
import dk.bjarkebjarke.tally.domain.list.OrderMove
import dk.bjarkebjarke.tally.domain.list.OrderPlan
import dk.bjarkebjarke.tally.domain.list.TallyList
import dk.bjarkebjarke.tally.domain.list.moved
import dk.bjarkebjarke.tally.domain.list.orderPlan
import dk.bjarkebjarke.tally.domain.list.startIds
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
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull

/**
 * [ItemOrders] over Firestore (M2-270.5.1, M2.md K13). The list's `sort` comes from the phone's copy of the list doc,
 * so it costs no read; while it is HAND, the order document has a listener of its own, kept and followed as the open
 * list's other two ([followed], [UnansweredListens], L19).
 *
 * A choice (M2-270.6.1) and a move (M2-270.6.2) are queued and not awaited, as in [FirestoreLists]. Nothing follows
 * one that the server refuses, so none reaches the session's denials: the copy then shows the order the server has
 * (K8, K11). A move is a step for Undo and Redo ([FirestoreItemSteps], M3-25.4). One that the phone has no room for is
 * refused before that, and told of there ([hasRoom], M2-372.1).
 */
class FirestoreItemOrders(
    private val session: FirestoreSession,
    private val auth: FirebaseAuth,
) : ItemOrders {
    constructor(session: FirestoreSession) : this(session, FirebaseAuth.getInstance())

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun open(listId: String): Flow<OpenOrder> =
        flow<OpenOrder> {
            val local = UnsentSince(listId)
            val doc = { session.list(listId) }
            val seen = { snap: DocumentSnapshot -> local.seen(snap.metadata.hasPendingWrites()) }
            session
                .listening({ doc().get(Source.CACHE) }, { snapshots(seen, register = it) }) {
                    listenTo(doc(), ListenSource.CACHE, it)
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
    ): OrderChoice {
        val doc = cached { session.list(listId) }
        val list = doc?.let(ListDocs::toList)?.takeUnless(TallyList::deleting)
        val plan = list?.takeIf(TallyList::editable)?.let { orderPlan(it.sort, hasHandOrder(doc), order) }
        return when {
            list == null -> OrderChoice.Failed
            plan == null -> OrderChoice.ReadOnly
            plan is OrderPlan.Nothing -> OrderChoice.Queued
            !session.hasRoom(listId, null) -> OrderChoice.Failed
            plan is OrderPlan.Sort -> sort(listId, plan.sort.name)
            else -> start(list)
        }
    }

    override suspend fun move(
        listId: String,
        move: HandMove,
    ): OrderMove {
        val uid = auth.currentUser?.uid
        return session.making(uid, listId) {
            val list = session.cachedList(listId)
            when {
                list == null -> {
                    OrderMove.Failed
                }

                !list.editable -> {
                    OrderMove.ReadOnly
                }

                !session.hasRoom(listId, null) -> {
                    OrderMove.Failed
                }

                else -> {
                    queued(OrderMove.Queued, OrderMove.Failed) {
                        session.move(listId, move)
                        session.histories.of(uid, listId)?.moved(move)
                    }
                }
            }
        }
    }

    private fun sort(
        listId: String,
        sort: String,
    ) = queue { session.list(listId).update(ListPayloads.sort(sort).toFirestore()) }

    private fun queue(write: () -> Unit) = queued(OrderChoice.Queued, OrderChoice.Failed, write)

    /**
     * The sort and the order document in one batch (K8), with the phone's items or, if some miss, the server's, whose
     * answer can take the last of the space: it is looked at again before the write.
     */
    private suspend fun start(list: TallyList): OrderChoice {
        val kept = session.keptLists.kept.value[list.id] // a refused new list, whose items go with either
        val unsent = kept?.items.orEmpty()
        val ids =
            read { session.items(list.id).get(Source.CACHE) }?.let { startIds(list, it, fromServer = false, unsent) }
                ?: read { serverItems(list.id) }?.let { startIds(list, it, fromServer = true, unsent) }
        return when {
            ids == null -> {
                OrderChoice.NeedsConnection
            }

            !session.hasRoom(list.id, null) -> {
                OrderChoice.Failed
            }

            else -> {
                queue {
                    val doc = session.list(list.id)
                    session
                        .firestore()
                        .batch()
                        .update(doc, ListPayloads.sort(ItemOrder.HAND.name).toFirestore())
                        .set(handOrderDoc(doc), OrderPayloads.start(ids).toFirestore())
                        .commit()
                }
            }
        }
    }

    /**
     * The server's answer, which fails at once offline, also while the connection returns and its listen is sent: a
     * listener of its own waits for that answer, as for a Share's read (M2-176.1).
     */
    private fun serverItems(listId: String): Task<QuerySnapshot> {
        val items = session.items(listId)
        session.unanswered
            .register<QuerySnapshot>(itemsKey(listId), { it.metadata.isFromCache }, { _, _ -> }) {
                items.addSnapshotListener(listenOptions(ListenSource.DEFAULT), it)
            }.remove()
        return items.get(Source.SERVER)
    }

    /** The items [get] answers within [READ_MS]; null when it fails, or never answers as a sign-out terminated it. */
    private suspend fun read(get: () -> Task<QuerySnapshot>): List<ListItem>? =
        try {
            withTimeoutOrNull(READ_MS) { started(get).await().documents.mapNotNull(::item) }
        } catch (expected: FirebaseFirestoreException) {
            null
        }

    private fun byHand(
        listId: String,
        local: UnsentSince,
    ): Flow<OpenOrder> {
        val doc = handOrderDoc(session.list(listId))
        return session
            .followed(orderKey(listId), document { doc }, local)
            .map(::openOrder)
            .catch { error ->
                if (error !is FirebaseFirestoreException) throw error
                emit(OpenOrder.NoDocument)
            }.onStart {
                // the copy may hold none, which is told of only once there is room (M2-372.3)
                val coming = session.roomToListen() || cached { doc } != null
                emit(if (coming) OpenOrder.Loading else OpenOrder.NoDocument)
            }
    }

    /**
     * A server listener tells of a doc that is not there only once the server answered, or when offline. A pending
     * `startedAt` is of no use here, so no estimate is asked for.
     */
    private fun openOrder(doc: DocumentSnapshot): OpenOrder =
        doc.getData(ServerTimestampBehavior.NONE)?.let { OpenOrder.ByHand(handOrder(it)) } ?: OpenOrder.NoDocument

    private companion object {
        /** As long as the client itself waits for a connection before it answers that it is offline. */
        const val READ_MS = 10_000L
    }
}

/**
 * Queues [move] on [listId]'s order document: an `update()`, never `set(merge)`, as it names each place it changes, and
 * fails when the document is gone (K10).
 */
internal fun FirestoreSession.move(
    listId: String,
    move: HandMove,
) {
    handOrderDoc(list(listId)).update(OrderPayloads.move(move.places, move.takeOut).toFirestore())
}
