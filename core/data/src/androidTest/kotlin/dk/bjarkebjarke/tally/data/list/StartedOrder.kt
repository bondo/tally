package dk.bjarkebjarke.tally.data.list

import com.google.firebase.firestore.FirebaseFirestore
import dk.bjarkebjarke.tally.data.shape.ListPayloads
import dk.bjarkebjarke.tally.data.shape.OrderPayloads
import dk.bjarkebjarke.tally.data.shape.toFirestore
import dk.bjarkebjarke.tally.domain.list.ItemOrder
import kotlinx.coroutines.tasks.await

/** The path of [listId]'s order document. */
internal fun orderPath(listId: String) = "lists/$listId/order/hand"

/** Chooses My order for [listId] the first time, with [ids], on the server: the app has no call for it yet. */
internal suspend fun startOrder(
    db: FirebaseFirestore,
    listId: String,
    ids: List<String> = emptyList(),
) {
    db
        .batch()
        .update(db.document("lists/$listId"), ListPayloads.sort(ItemOrder.HAND.name).toFirestore())
        .set(db.document(orderPath(listId)), OrderPayloads.start(ids).toFirestore())
        .commit()
        .await()
}
