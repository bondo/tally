package dk.bjarkebjarke.tally.domain.list

/** What follows the denial of an item change after [DeniedLists.changeDenied]. */
enum class ListDenial { Classify, Held, Dropped }

/** M2-128.4: the item changes denied behind this client's own create of their list. No behaviour yet: a stub. */
class DeniedLists<T : Any> {
    private val held = ArrayList<T>()
    private var last = "" to 0L

    fun changed(number: Long) {
        last = last.first to number
    }

    fun createDenied(listId: String) {
        last = listId to last.second
    }

    fun changeDenied(
        listId: String,
        number: Long,
        payload: T,
    ): ListDenial {
        last = listId to number
        return if (held.contains(payload)) ListDenial.Held else ListDenial.Classify
    }

    fun back(listId: String): List<T> = held.also { last = listId to last.second }

    fun gone(listId: String) {
        last = listId to last.second
    }
}
