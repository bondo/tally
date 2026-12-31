package dk.bjarkebjarke.tally.list

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import dk.bjarkebjarke.tally.domain.list.DeletedEntries
import dk.bjarkebjarke.tally.domain.list.DeletedEntriesStore
import kotlinx.coroutines.flow.first
import java.io.IOException
import java.time.LocalDate

private val DAY = longPreferencesKey("day")
private val COUNT = intPreferencesKey("count")

/**
 * How many entries of lists' histories the phone deleted on the last day it did (M3-12.1.2.1), in an app-private
 * [DataStore] of its own, which survives a restart and a sign-out: nothing in it is of a user. A save is written to
 * disk before it returns, if the phone can write it, so before its page is sent.
 */
class DataStoreDeletedEntries(
    private val dataStore: DataStore<Preferences>,
) : DeletedEntriesStore {
    override suspend fun read(): DeletedEntries? =
        try {
            val stored = dataStore.data.first()
            stored[DAY]?.let { DeletedEntries(LocalDate.ofEpochDay(it), stored[COUNT] ?: 0) }
        } catch (ignored: IOException) {
            null // justified: an unreadable file is the same as no count, as the port says
        }

    override suspend fun save(deleted: DeletedEntries) {
        try {
            dataStore.edit {
                it[DAY] = deleted.day.toEpochDay()
                it[COUNT] = deleted.count
            }
        } catch (ignored: IOException) {
            // justified: the count then holds as long as the process, as the port says
        }
    }
}
