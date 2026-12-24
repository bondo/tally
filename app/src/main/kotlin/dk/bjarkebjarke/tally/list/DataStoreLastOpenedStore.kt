package dk.bjarkebjarke.tally.list

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import dk.bjarkebjarke.tally.domain.list.ItemFilter
import dk.bjarkebjarke.tally.domain.list.LastOpenedStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException

/** Before a list id in the key of its filter; an id holds no slash, so it cannot be taken for a time's key. */
private const val FILTER_PREFIX = "filter/"

/**
 * The last-opened times (M2.md L18, OQ-35, privacy Q13) and filters (M2-170) in an app-private [DataStore]: one long
 * entry per list id, and one string entry per list whose filter was chosen, which survive a restart but not a
 * reinstall. A write that fails (disk, corrupt file) answers false.
 */
class DataStoreLastOpenedStore(
    private val dataStore: DataStore<Preferences>,
) : LastOpenedStore {
    override suspend fun all(): Map<String, Long> =
        try {
            dataStore.data.first().times()
        } catch (ignored: IOException) {
            emptyMap() // justified: an unreadable file is the same as no times, they only order the lists
        }

    override fun times(): Flow<Map<String, Long>> =
        dataStore.data
            .map { it.times() }
            .catch { e ->
                if (e !is IOException) throw e
                emit(emptyMap()) // justified: an unreadable file is the same as no times, they only order the lists
            }

    override suspend fun save(
        listId: String,
        atMs: Long,
    ) = write { it[longPreferencesKey(listId)] = atMs }

    override suspend fun filter(listId: String): ItemFilter {
        val stored =
            try {
                dataStore.data.first()[stringPreferencesKey(FILTER_PREFIX + listId)]
            } catch (ignored: IOException) {
                null // justified: an unreadable file is the same as no filter, the list shows everything
            }
        return ItemFilter.entries.firstOrNull { it.name == stored } ?: ItemFilter.ALL
    }

    override suspend fun saveFilter(
        listId: String,
        filter: ItemFilter,
    ) = write { it[stringPreferencesKey(FILTER_PREFIX + listId)] = filter.name }

    override suspend fun retain(visible: Set<String>) =
        write { prefs ->
            prefs
                .asMap()
                .keys
                .filter { it.name.removePrefix(FILTER_PREFIX) !in visible }
                .forEach { prefs.remove(it) }
        }

    override suspend fun clear() = write { it.clear() }

    private suspend fun write(change: (MutablePreferences) -> Unit): Boolean =
        try {
            dataStore.edit(change)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (ignored: IOException) {
            false
        }
}

private fun Preferences.times(): Map<String, Long> =
    asMap()
        .mapNotNull { (key, value) ->
            (value as? Long)?.let { key.name to it }
        }.toMap()
