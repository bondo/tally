package dk.bjarkebjarke.tally.account

import android.content.Context
import dk.bjarkebjarke.tally.domain.account.DeletionMarker
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

private const val FILE = "deletion_marker"
private const val UID = "uid"

/** M1-32.4: the deletion marker in app-private preferences. */
class PreferencesDeletionMarker(
    context: Context,
    private val io: CoroutineDispatcher,
) : DeletionMarker {
    private val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    override suspend fun uid(): String? = withContext(io) { prefs.getString(UID, null) }

    override suspend fun save(uid: String): Boolean = false

    override suspend fun delete(): Boolean = false
}
