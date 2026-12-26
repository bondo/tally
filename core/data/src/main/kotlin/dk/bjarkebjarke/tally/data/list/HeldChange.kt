package dk.bjarkebjarke.tally.data.list

import dk.bjarkebjarke.tally.domain.list.DeniedLists

/** M2-128.4.1: an item change denied behind its new list's own create ([DeniedLists]): what follows that create. */
internal interface HeldChange {
    /** Nothing keeps the change any more: followed as if denied now. [landed]: its list just landed, so it is empty. */
    fun back(landed: Boolean)

    /** The list was refused for good. */
    fun lost()

    /** The list was deleted here: the change is not sent again and not told of. */
    fun dropped()
}
