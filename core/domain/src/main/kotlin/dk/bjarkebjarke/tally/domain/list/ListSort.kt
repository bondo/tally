package dk.bjarkebjarke.tally.domain.list

import kotlinx.coroutines.flow.Flow

/** How the Lists screen orders the lists (LIST-01.6): the choice is kept on the device only. */
enum class ListSort(
    val stored: String,
) {
    LAST_OPENED("last_opened"),
    NAME("name"),
    ;

    companion object {
        /** The choice stored as [value]; Last opened for nothing stored or a name this version does not know. */
        fun fromStored(value: String?): ListSort = entries.firstOrNull { it.stored == value } ?: LAST_OPENED
    }
}

/**
 * The Lists screen's order and type choices (LIST-01.6, LIST-07.3) in app-private storage: not synced, not part of any
 * list, and kept at sign-out. An implementation throws nothing but `CancellationException`.
 */
interface ListSortStore {
    /** The stored choice, again after each write; Last opened until one is stored or when it cannot be read. */
    fun choice(): Flow<ListSort>

    /** Stores [sort] in place of any other; false when it could not be written. */
    suspend fun save(sort: ListSort): Boolean

    /** The stored type filter (LIST-07.3), again after each write; All until stored or when it cannot be read. */
    fun shownType(): Flow<ListTypeFilter>

    /** Stores [filter] in place of any other; false when it could not be written. */
    suspend fun saveShownType(filter: ListTypeFilter): Boolean
}
