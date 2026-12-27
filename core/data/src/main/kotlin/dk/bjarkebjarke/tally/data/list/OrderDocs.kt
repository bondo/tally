package dk.bjarkebjarke.tally.data.list

import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import dk.bjarkebjarke.tally.domain.list.HandOrder
import dk.bjarkebjarke.tally.domain.list.ItemOrder

/** A list's `sort` as stored: KIND when missing or unknown (M2.md section 9). */
internal fun itemOrder(sort: Any?): ItemOrder = if (sort == ItemOrder.HAND.name) ItemOrder.HAND else ItemOrder.KIND

/**
 * `lists/{lid}/order/hand`'s [data] as it may be (M2.md K14): `start` is the ids in one text, and an entry of `placed`
 * that is no text is kept as an empty one, which [HandOrder] reads as no place but still counts as an entry (K12).
 */
internal fun handOrder(data: Map<String, Any?>): HandOrder {
    val start = (data["start"] as? String).orEmpty().chunked(ID_LENGTH)
    val placed = (data["placed"] as? Map<*, *>).orEmpty()
    return HandOrder(start, placed.entries.associate { "${it.key}" to (it.value as? String).orEmpty() })
}

/** [list]'s My order, one document, there once My order was chosen the first time and until the list is deleted. */
internal fun handOrderDoc(list: DocumentReference): DocumentReference = list.collection("order").document("hand")

/** Whether My order was ever chosen for [list] (K19), which has its [handOrderDoc] then, also in today's order. */
internal fun hasHandOrder(list: DocumentSnapshot): Boolean = list.contains("sort")

/** The length of an item's auto-id. */
private const val ID_LENGTH = 20
