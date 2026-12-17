package dk.bjarkebjarke.tally.update

import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import dk.bjarkebjarke.tally.domain.config.MinVersionStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

private val KEY = longPreferencesKey("min_version_code")

/**
 * The last minimum read, in an app-private Preferences [DataStore], so an offline start can use it (START-01). Reads
 * and writes run on [io]: the gate is collected on Main. An unreadable file reads as no minimum, and a write that
 * fails changes nothing: the gate reads the minimum online again at the next start.
 */
class PreferencesMinVersionStore(
    private val dataStore: DataStore<Preferences>,
    private val io: CoroutineDispatcher,
) : MinVersionStore {
    override suspend fun last(): Long? =
        withContext(io) {
            try {
                dataStore.data.first()[KEY]
            } catch (ignored: IOException) {
                null // justified: an unreadable file is the same as no minimum read yet
            }
        }

    override suspend fun save(minVersionCode: Long?) =
        withContext(io) {
            try {
                dataStore.edit { if (minVersionCode == null) it.remove(KEY) else it[KEY] = minVersionCode }
                Unit
            } catch (e: CancellationException) {
                throw e
            } catch (ignored: IOException) {
                // justified: a failed write leaves the old minimum, which only matters offline
            }
        }
}

/** The min-version DataStore over [file], for the app and its tests; a corrupt file is replaced by an empty one. */
fun minVersionDataStore(
    scope: CoroutineScope,
    file: () -> File,
): DataStore<Preferences> =
    PreferenceDataStoreFactory.create(
        corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
        scope = scope,
        produceFile = file,
    )
