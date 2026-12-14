package dk.bjarkebjarke.tally.domain.list

/** What follows the denial of a tick or edit (an [ItemWrite.Update]) after [DeniedCreates.updateDenied]. */
enum class UpdateDenial {
    /** Classified and followed as M2-20.2 does ([CountedWrites.classify], [CountedWrites.after]). */
    Classify,

    /** Held till its item's denied create is answered ([DeniedCreates.back], [DeniedCreates.gone]). */
    Held,

    /** Classified as [Classify], but an [DeniedWrite.ItemRemoved] is not shown: the item's own create was lost. */
    Quiet,
}

/** M2-20.4 (stub: nothing is held). */
class DeniedCreates<T : Any> {
    private val noted = HashMap<Pair<String, String>, Long>()

    fun sent(
        listId: String,
        itemId: String,
        number: Long,
    ) {
        noted[listId to itemId] = number
    }

    fun denied(
        listId: String,
        itemId: String,
        number: Long,
    ) {
        noted[listId to itemId] = number
    }

    fun updateDenied(
        listId: String,
        itemId: String,
        number: Long,
        held: T,
    ): UpdateDenial = UpdateDenial.Classify.also { noted[listId to itemId] = number + held.hashCode() }

    fun back(
        listId: String,
        itemId: String,
        number: Long,
    ): List<T> = emptyList<T>().also { noted[listId to itemId] = number }

    fun gone(
        listId: String,
        itemId: String,
        number: Long,
    ) {
        noted[listId to itemId] = number
    }
}
