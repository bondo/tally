package dk.bjarkebjarke.tally.list

import android.annotation.SuppressLint
import android.content.Context
import dk.bjarkebjarke.tally.domain.list.DeletedEntries
import dk.bjarkebjarke.tally.domain.list.DeletedEntriesStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.time.LocalDate

private const val FILE = "deleted_entries"
private const val DAY = "day"
private const val COUNT = "count"

/**
 * How many entries of lists' histories the phone deleted on the last day it did (M3-12.1.2), in app-private
 * preferences, which survive a restart and a sign-out: nothing in it is of a user. Each is written to disk before its
 * page is sent, on [io].
 */
class PreferencesDeletedEntries(
    context: Context,
    private val io: CoroutineDispatcher,
) : DeletedEntriesStore {
    private val prefs by lazy { context.getSharedPreferences(FILE, Context.MODE_PRIVATE) }

    override suspend fun read(): DeletedEntries? =
        withContext(io) {
            if (DAY in
                prefs
            ) {
                DeletedEntries(LocalDate.ofEpochDay(prefs.getLong(DAY, 0)), prefs.getInt(COUNT, 0))
            } else {
                null
            }
        }

    @SuppressLint("UseKtx") // justified: the KTX edit has lint ask for apply, which a process that ends can lose
    override suspend fun save(deleted: DeletedEntries) {
        withContext(io) {
            val edit = prefs.edit().putLong(DAY, deleted.day.toEpochDay()).putInt(COUNT, deleted.count)
            edit.commit()
        }
    }
}
