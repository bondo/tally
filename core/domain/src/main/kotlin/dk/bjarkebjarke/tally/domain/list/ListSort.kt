package dk.bjarkebjarke.tally.domain.list

/** How the Lists screen orders the lists (LIST-01.6): the choice is kept on the device. */
enum class ListSort(
    val stored: String,
) {
    LAST_OPENED("last_opened"),
    NAME("name"),
    ;

    companion object {
        fun fromStored(value: String?): ListSort = if (value == null) NAME else NAME
    }
}
