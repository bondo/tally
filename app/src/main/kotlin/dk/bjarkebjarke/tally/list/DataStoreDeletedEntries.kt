package dk.bjarkebjarke.tally.list

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import dk.bjarkebjarke.tally.domain.list.DeletedEntries
import dk.bjarkebjarke.tally.domain.list.DeletedEntriesStore

/** A stub for its failing tests (M3-12.1.2.1). */
class DataStoreDeletedEntries(
    val dataStore: DataStore<Preferences>,
) : DeletedEntriesStore {
    override suspend fun read(): DeletedEntries? = null

    override suspend fun save(deleted: DeletedEntries) = Unit
}
