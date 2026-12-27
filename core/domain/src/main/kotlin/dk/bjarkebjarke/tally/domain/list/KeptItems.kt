package dk.bjarkebjarke.tally.domain.list

/** The items of one open list as last read, so an item that did not change stays the same object. */
class KeptItems {
    /** [items], equal to them and in their order. */
    fun keep(items: List<ListItem>): List<ListItem> = items
}
