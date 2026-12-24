package dk.bjarkebjarke.tally.account

import android.annotation.SuppressLint
import android.content.Context
import dk.bjarkebjarke.tally.domain.account.CrashReports
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

private const val FILE = "crash_reports"
private const val SENDING = "sending"

/**
 * M1-122 (privacy Q3): the "Send crash reports" choice in app-private preferences, off until the user turns it on.
 * [collection] tells Crashlytics (setCrashlyticsCollectionEnabled); the manifest keeps it off until [applyStored]
 * runs at start-up. Crashlytics writes a crash report to disk even while collection is off and would send it once
 * collection is turned on, so while the choice is off [deleteUnsent] (deleteUnsentReports) runs: a crash from the
 * switched-off period is never sent (privacy text section 5: reports go only when the switch is on). Nothing here sets
 * a user id or custom keys (privacy Q13).
 */
class PreferencesCrashReports(
    context: Context,
    private val collection: (Boolean) -> Unit,
    private val deleteUnsent: () -> Unit,
    private val io: CoroutineDispatcher,
) : CrashReports {
    private val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    override suspend fun isSending(): Boolean = withContext(io) { stored() }

    private fun stored(): Boolean = prefs.getBoolean(SENDING, false)

    @SuppressLint("UseKtx") // justified: the KTX edit drops the commit result the clear needs
    override suspend fun setSending(on: Boolean): Boolean =
        withContext(io) {
            val saved = prefs.edit().putBoolean(SENDING, on).commit()
            collection(on)
            if (!on) deleteUnsent()
            saved
        }

    /** At start-up, before anything can crash: Crashlytics follows the stored choice. */
    fun applyStored() {
        val on = stored()
        collection(on)
        if (!on) deleteUnsent()
    }
}
