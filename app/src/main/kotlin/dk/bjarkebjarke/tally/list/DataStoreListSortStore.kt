package dk.bjarkebjarke.tally.list

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import dk.bjarkebjarke.tally.domain.list.ListSort
import dk.bjarkebjarke.tally.domain.list.ListSortStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/** The Lists screen's order choice (LIST-01.6) in an app-private [DataStore]. */
class DataStoreListSortStore(
    private val dataStore: DataStore<Preferences>,
) : ListSortStore {
    override fun choice(): Flow<ListSort> = flowOf(ListSort.LAST_OPENED.also { dataStore.hashCode() })

    override suspend fun save(sort: ListSort): Boolean = false
}

/** The order-choice DataStore over [file], one way for the app and its tests (stub). */
fun listSortDataStore(
    scope: kotlinx.coroutines.CoroutineScope,
    file: () -> java.io.File,
): DataStore<Preferences> = lastOpenedDataStore(scope, file)
