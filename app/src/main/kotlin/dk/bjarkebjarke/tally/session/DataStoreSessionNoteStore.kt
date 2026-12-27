package dk.bjarkebjarke.tally.session

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import dk.bjarkebjarke.tally.domain.session.SessionNote
import dk.bjarkebjarke.tally.domain.session.SessionNoteStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

private val NOTE_KEY = stringPreferencesKey("session")
private val STORED =
    mapOf(
        "open" to SessionNote.Open,
        "ended" to SessionNote.Ended,
        "lost" to SessionNote.EndedUnsentLost,
    )

/**
 * The [SessionNote] (M2-374) in an app-private [DataStore], one word that says nothing of the account. A word this app
 * does not know and an unreadable file read as none: the note only decides a line on the sign-in screen.
 */
class DataStoreSessionNoteStore(
    private val dataStore: DataStore<Preferences>,
) : SessionNoteStore {
    override fun note(): Flow<SessionNote?> =
        dataStore.data
            .catch { e ->
                if (e !is IOException) throw e
                emit(emptyPreferences()) // justified: unreadable is the same as no note
            }.map { it.note() }

    override suspend fun update(change: (SessionNote?) -> SessionNote?): Boolean =
        try {
            dataStore.edit { stored ->
                val note = change(stored.note())
                if (note == null) stored.clear() else stored[NOTE_KEY] = STORED.entries.first { it.value == note }.key
            }
            true
        } catch (ignored: IOException) {
            false
        }
}

private fun Preferences.note(): SessionNote? = STORED[this[NOTE_KEY]]
