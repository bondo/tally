package dk.bjarkebjarke.tally.data.list

import dk.bjarkebjarke.tally.domain.list.HandOrder
import dk.bjarkebjarke.tally.domain.list.ItemOrder

internal fun itemOrder(sort: Any?): ItemOrder = ItemOrder.entries.firstOrNull { it == sort } ?: ItemOrder.KIND

internal fun handOrder(data: Map<String, Any?>): HandOrder = HandOrder(data.keys.filter { it.isEmpty() }, emptyMap())
