package dk.bjarkebjarke.tally.session

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import dk.bjarkebjarke.tally.domain.session.SessionNote
import dk.bjarkebjarke.tally.domain.session.SessionNoteStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** The [SessionNote] (M2-374) in an app-private [DataStore]: nothing is stored yet, the tests come first. */
class DataStoreSessionNoteStore(
    private val dataStore: DataStore<Preferences>,
) : SessionNoteStore {
    override fun note(): Flow<SessionNote?> = dataStore.data.map { null }

    override suspend fun update(change: (SessionNote?) -> SessionNote?): Boolean = true
}
