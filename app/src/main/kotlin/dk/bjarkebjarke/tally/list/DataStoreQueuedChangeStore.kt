package dk.bjarkebjarke.tally.list

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import dk.bjarkebjarke.tally.domain.list.QueuedChange
import dk.bjarkebjarke.tally.domain.list.QueuedChangeStore
import dk.bjarkebjarke.tally.domain.list.Wanted
import kotlinx.coroutines.flow.first
import java.io.IOException
import java.time.Instant

private val QUEUED_KEY = stringPreferencesKey("queued")
private const val NONE = "-"
private const val IDS = 3 // of the change, the list and the item, before what is wanted
private const val REFUSED = 6 // after what is wanted

/**
 * The unanswered changes (M2-213) in an app-private [DataStore]: one line per change, its ids and what it wants, never
 * a name. A line this app cannot read is dropped, and an unreadable file reads as none: they only decide a message.
 */
class DataStoreQueuedChangeStore(
    private val dataStore: DataStore<Preferences>,
) : QueuedChangeStore {
    override suspend fun all(): List<QueuedChange> =
        try {
            dataStore.data.first().changes()
        } catch (ignored: IOException) {
            emptyList() // justified: an unreadable file is the same as no changes, they only decide a message
        }

    override suspend fun update(change: (List<QueuedChange>) -> List<QueuedChange>): Boolean =
        try {
            dataStore.edit { it[QUEUED_KEY] = change(it.changes()).joinToString("\n", transform = ::line) }
            true
        } catch (ignored: IOException) {
            false
        }
}

private fun Preferences.changes(): List<QueuedChange> = this[QUEUED_KEY].orEmpty().lines().mapNotNull(::change)

private fun line(change: QueuedChange): String =
    with(change) { listOf(id, listId, itemId, wanted.there, wanted.have, wanted.was, refused) }
        .joinToString(" ") { it?.toString() ?: NONE }

private fun change(line: String): QueuedChange? =
    runCatching {
        val parts = line.split(" ").map { part -> part.takeIf { it != NONE } }
        val (id, listId, itemId) = parts
        val (there, have, was) = parts.drop(IDS)
        val wanted = Wanted(checkNotNull(there).toBooleanStrict(), have?.toBooleanStrict(), was?.let(Instant::parse))
        val refused = parts.getOrNull(REFUSED).toBoolean() // a line from before M2-213.4 has none
        QueuedChange(checkNotNull(id), checkNotNull(listId), itemId, wanted, refused)
    }.getOrNull()
