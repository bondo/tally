package dk.bjarkebjarke.tally.list

import android.content.Context
import androidx.core.content.edit
import dk.bjarkebjarke.tally.domain.list.DeletedEntries
import dk.bjarkebjarke.tally.domain.list.DeletedEntriesStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.time.LocalDate

private const val FILE = "deleted_entries"
private const val DAY = "day"
private const val COUNT = "count"

/**
 * How many entries of lists' histories the phone deleted on the last day it did (M3-12.1.2.1), in app-private
 * preferences, which survive a restart and a sign-out: nothing in it is of a user. A save is written to disk before it
 * returns, if the phone can write it, so before its page is sent. Reads and writes run on [io].
 */
class PreferencesDeletedEntries(
    context: Context,
    private val io: CoroutineDispatcher,
) : DeletedEntriesStore {
    private val prefs by lazy { context.getSharedPreferences(FILE, Context.MODE_PRIVATE) }

    override suspend fun read(): DeletedEntries? =
        withContext(io) {
            val day = if (prefs.contains(DAY)) LocalDate.ofEpochDay(prefs.getLong(DAY, 0)) else null
            day?.let { DeletedEntries(it, prefs.getInt(COUNT, 0)) }
        }

    override suspend fun save(deleted: DeletedEntries) =
        withContext(io) {
            prefs.edit(commit = true) {
                putLong(DAY, deleted.day.toEpochDay())
                putInt(COUNT, deleted.count)
            }
        }
}
