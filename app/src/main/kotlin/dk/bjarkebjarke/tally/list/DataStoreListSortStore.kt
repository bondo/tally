package dk.bjarkebjarke.tally.list

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import dk.bjarkebjarke.tally.domain.list.ListSort
import dk.bjarkebjarke.tally.domain.list.ListSortStore
import dk.bjarkebjarke.tally.domain.list.ListTypeFilter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import java.io.File
import java.io.IOException

private val SORT_KEY = stringPreferencesKey("list_sort")

/**
 * The Lists screen's order choice (LIST-01.6, M2-96) in an app-private [DataStore]: one string entry, which survives a
 * restart but not a reinstall, and is not synced. A write that fails (disk) answers false; an unreadable file reads as
 * the default, Last opened.
 */
class DataStoreListSortStore(
    private val dataStore: DataStore<Preferences>,
) : ListSortStore {
    override fun choice(): Flow<ListSort> =
        dataStore.data
            .map { ListSort.fromStored(it[SORT_KEY]) }
            .catch { e ->
                if (e !is IOException) throw e
                emit(ListSort.LAST_OPENED) // justified: unreadable is the same as no choice
            }

    override suspend fun save(sort: ListSort): Boolean =
        try {
            dataStore.edit { it[SORT_KEY] = sort.stored }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (ignored: IOException) {
            false
        }

    override fun shownType(): Flow<ListTypeFilter> = flowOf(ListTypeFilter.COLLECTION)

    override suspend fun saveShownType(filter: ListTypeFilter): Boolean = filter == ListTypeFilter.ALL
}

/** The order-choice DataStore over [file], for the app and its tests; a corrupt file is replaced by an empty one. */
fun listSortDataStore(
    scope: CoroutineScope,
    file: () -> File,
): DataStore<Preferences> = lastOpenedDataStore(scope, file)
