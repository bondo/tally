package dk.bjarkebjarke.tally.domain.list

/** [sortItems] for one open list, over and over: [onSort] is told of each sort, [onKey] of each name's key made. */
class ItemSorter(
    private val onSort: () -> Unit = {},
    private val onKey: (String) -> Unit = {},
) {
    fun sort(
        kind: ListKind,
        items: List<ListItem>,
    ): List<ListItem> {
        onSort()
        items.forEach { onKey(it.name) }
        return sortItems(kind, items)
    }
}
