package dk.bjarkebjarke.tally.list

import android.content.Context
import dk.bjarkebjarke.tally.domain.list.DeletedEntries
import dk.bjarkebjarke.tally.domain.list.DeletedEntriesStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/** The phone's copy of the count of M3-12.1.2.1, not kept yet. */
class PreferencesDeletedEntries(
    private val context: Context,
    private val io: CoroutineDispatcher,
) : DeletedEntriesStore {
    override suspend fun read(): DeletedEntries? = null

    override suspend fun save(deleted: DeletedEntries) = withContext(io) { check(context.packageName.isNotEmpty()) }
}
