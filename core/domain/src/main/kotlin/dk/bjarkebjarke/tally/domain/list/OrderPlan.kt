package dk.bjarkebjarke.tally.domain.list

/** What choosing an order writes (M2.md K7, K8). */
sealed interface OrderPlan {
    /** The list is in that order already. */
    data object Nothing : OrderPlan

    /** The list's [sort] alone, which needs no item: My order was started before. */
    data class Sort(
        val sort: ItemOrder,
    ) : OrderPlan

    /** The first choice of My order: the sort and, in the same batch, the order document with its [startIds]. */
    data object Start : OrderPlan
}

/** What choosing [chosen] writes on a list in [current]; [started]: My order was chosen for it before. */
fun orderPlan(
    current: ItemOrder,
    started: Boolean,
    chosen: ItemOrder,
): OrderPlan =
    when {
        chosen == current -> OrderPlan.Nothing
        started || chosen == ItemOrder.KIND -> OrderPlan.Sort(chosen)
        else -> OrderPlan.Start
    }

/**
 * The ids My order of [list] starts with, in today's order: all [items], also those a filter hides, and [unsent]: what
 * is shown of a new list till all of it is sent again, which wins over the same item in [items]. They can never be
 * changed, so null unless [items] are the whole list: the server's answer, or a copy with as many as [list] counts.
 */
fun startIds(
    list: TallyList,
    items: List<ListItem>,
    fromServer: Boolean,
    unsent: List<ListItem> = emptyList(),
): List<String>? =
    sortItems(list.kind, (unsent + items).distinctBy { it.id })
        .map { it.id }
        .takeIf { fromServer || items.size == list.itemCount }

/**
 * What moving [id] to [drop] writes on [open], shown in [order]; null when that changes nothing. Entries without an
 * item are taken out (K12) only when as many items are here as the list counts: a copy that misses some of them would
 * take their places away.
 */
fun movePlan(
    order: HandOrder,
    open: OpenList.Open,
    id: String,
    drop: Drop,
): HandMove? {
    val move = order.move(open.items, id, drop, open.unconfirmed)
    return if (open.items.size == open.list.itemCount) move else move?.copy(takeOut = emptySet())
}
