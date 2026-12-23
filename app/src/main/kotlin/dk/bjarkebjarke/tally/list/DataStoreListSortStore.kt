package dk.bjarkebjarke.tally.list

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import dk.bjarkebjarke.tally.domain.list.ListSort
import dk.bjarkebjarke.tally.domain.list.ListSortStore
import dk.bjarkebjarke.tally.domain.list.ListTypeFilter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.File
import java.io.IOException

private val SORT_KEY = stringPreferencesKey("list_sort")
private val TYPE_KEY = stringPreferencesKey("list_type")

/**
 * The Lists screen's order and type choices (LIST-01.6, M2-96; LIST-07.3, M2-198.1) in an app-private [DataStore]: a
 * string entry each, which survive a restart but not a reinstall, and are not synced. A write that fails (disk) answers
 * false; an unreadable file reads as the defaults, Last opened and All.
 */
class DataStoreListSortStore(
    private val dataStore: DataStore<Preferences>,
) : ListSortStore {
    override fun choice(): Flow<ListSort> = read { ListSort.fromStored(it[SORT_KEY]) }

    override suspend fun save(sort: ListSort): Boolean = write(SORT_KEY, sort.stored)

    override fun shownType(): Flow<ListTypeFilter> = read { ListTypeFilter.fromStored(it[TYPE_KEY]) }

    override suspend fun saveShownType(filter: ListTypeFilter): Boolean = write(TYPE_KEY, filter.stored)

    /** An unreadable file reads as nothing stored. */
    private fun <T> read(value: (Preferences) -> T): Flow<T> =
        dataStore.data
            .catch { e ->
                if (e !is IOException) throw e
                emit(emptyPreferences()) // justified: unreadable is the same as no choice
            }.map(value)

    private suspend fun write(
        key: Preferences.Key<String>,
        value: String,
    ): Boolean =
        try {
            dataStore.edit { it[key] = value }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (ignored: IOException) {
            false
        }
}

/** The order-choice DataStore over [file], for the app and its tests; a corrupt file is replaced by an empty one. */
fun listSortDataStore(
    scope: CoroutineScope,
    file: () -> File,
): DataStore<Preferences> = lastOpenedDataStore(scope, file)
