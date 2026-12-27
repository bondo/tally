package dk.bjarkebjarke.tally.domain.list

/** The items of one open list as last read, so an item that did not change stays the same object. Not thread safe. */
class KeptItems {
    private var last = emptyList<ListItem>()

    /** [items], equal to them and in their order: each one the object kept before where it equals that. */
    fun keep(items: List<ListItem>): List<ListItem> {
        if (items != last) {
            val before = last.associateBy { it.id }
            last = items.map { item -> before[item.id]?.takeIf { it == item } ?: item }
        }
        return last
    }
}
