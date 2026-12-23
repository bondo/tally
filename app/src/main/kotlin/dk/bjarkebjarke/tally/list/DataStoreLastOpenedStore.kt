package dk.bjarkebjarke.tally.list

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import dk.bjarkebjarke.tally.domain.list.LastOpenedStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException

/**
 * The last-opened times (M2.md L18, OQ-35, privacy Q13) and the pins (LIST-01.9) in an app-private [DataStore]: one
 * long entry per opened list id and one entry under [PIN] per pinned one, which survive a restart but not a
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

    override fun pinned(): Flow<Set<String>> =
        dataStore.data
            .map { it.pins() }
            .catch { e ->
                if (e !is IOException) throw e
                emit(emptySet()) // justified: an unreadable file is the same as no pins, they only order the lists
            }

    override suspend fun setPinned(
        listId: String,
        pinned: Boolean,
    ) = write {
        val key = booleanPreferencesKey(PIN + listId)
        if (pinned) it[key] = true else it.remove(key)
    }

    override suspend fun retain(visible: Set<String>) =
        write { prefs ->
            prefs
                .asMap()
                .keys
                .filter { it.name.removePrefix(PIN) !in visible }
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

// A list id has no colon (Firestore auto ids are letters and digits), so a pin never takes a time's key
private const val PIN = "pin:"

private fun Preferences.pins(): Set<String> =
    asMap()
        .keys
        .filter { it.name.startsWith(PIN) }
        .mapTo(mutableSetOf()) { it.name.removePrefix(PIN) }

private fun Preferences.times(): Map<String, Long> =
    asMap()
        .mapNotNull { (key, value) ->
            (value as? Long)?.let { key.name to it }
        }.toMap()
