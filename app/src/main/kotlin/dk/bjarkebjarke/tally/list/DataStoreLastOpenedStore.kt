package dk.bjarkebjarke.tally.list

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import dk.bjarkebjarke.tally.domain.list.LastOpenedStore

/** Stub (M2-26): the DataStore-backed store comes in the next commit. */
class DataStoreLastOpenedStore(
    private val dataStore: DataStore<Preferences>,
) : LastOpenedStore {
    override suspend fun all(): Map<String, Long> = emptyMap<String, Long>().also { dataStore.data }

    override suspend fun save(
        listId: String,
        atMs: Long,
    ) = false

    override suspend fun retain(visible: Set<String>) = false

    override suspend fun clear() = false
}
