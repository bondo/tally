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
 * The ids My order of [list] starts with: all [items] in today's order, also those a filter hides. They can never be
 * changed, so null unless [items] are the whole list: the server's answer, or a copy with as many as the list counts.
 */
fun startIds(
    list: TallyList,
    items: List<ListItem>,
    fromServer: Boolean,
    unsent: List<ListItem> = emptyList(),
): List<String>? {
    val all = (items + unsent).distinctBy { it.id }
    return sortItems(list.kind, all).map { it.id }.takeIf { fromServer || all.size == list.itemCount }
}
