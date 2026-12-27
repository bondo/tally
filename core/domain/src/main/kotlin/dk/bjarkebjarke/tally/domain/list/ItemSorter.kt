package dk.bjarkebjarke.tally.domain.list

/**
 * [sortItems] for one open list, over and over, in the same order: each name's sort key is made once while an item has
 * that name, and the items of the last call are not sorted again. [onSort] is told of each sort, [onKey] of each name's
 * key made. Not thread safe.
 */
class ItemSorter(
    private val onSort: () -> Unit = {},
    private val onKey: (String) -> Unit = {},
) {
    private var keys = emptyMap<String, List<Int>>()
    private var last: Sorted? = null

    fun sort(
        kind: ListKind,
        items: List<ListItem>,
    ): List<ListItem> {
        last?.takeIf { it.kind == kind && it.items == items }?.let { return it.sorted }
        onSort()
        val kept = HashMap<String, List<Int>>()
        val sorted =
            sortItems(kind, items) { name ->
                kept.getOrPut(name) { keys[name] ?: nameSortKey(name).also { onKey(name) } }
            }
        keys = kept // the keys of names no longer there are dropped
        last = Sorted(kind, items, sorted)
        return sorted
    }

    private class Sorted(
        val kind: ListKind,
        val items: List<ListItem>,
        val sorted: List<ListItem>,
    )
}
