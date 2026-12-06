package dk.bjarkebjarke.tally.account

import android.annotation.SuppressLint
import android.content.Context
import dk.bjarkebjarke.tally.domain.account.DeletionMarker
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

private const val FILE = "deletion_marker"
private const val UID = "uid"

/**
 * The account deletion's marker (M1-32.4) in app-private preferences, which survive a restart but not a reinstall.
 * Writes are commits, not applies: a deletion starts only once its marker is on disk, and the clear answers false when
 * the marker could not be deleted. Reads and writes run on [io].
 */
class PreferencesDeletionMarker(
    context: Context,
    private val io: CoroutineDispatcher,
) : DeletionMarker {
    private val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    override suspend fun uid(): String? = withContext(io) { prefs.getString(UID, null) }

    @SuppressLint("UseKtx") // justified: the KTX edit drops the commit result the deletion needs
    override suspend fun save(uid: String): Boolean = withContext(io) { prefs.edit().putString(UID, uid).commit() }

    @SuppressLint("UseKtx") // justified: the KTX edit drops the commit result the sign-out needs
    override suspend fun delete(): Boolean = withContext(io) { prefs.edit().clear().commit() }
}
