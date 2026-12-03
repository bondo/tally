package dk.bjarkebjarke.tally.account

import android.content.Context
import androidx.core.content.edit
import dk.bjarkebjarke.tally.domain.account.CrashReports

private const val FILE = "crash_reports"
private const val SENDING = "sending"

/**
 * M1-122 (privacy Q3): the "Send crash reports" choice in app-private preferences, off until the user turns it on.
 * [collection] tells Crashlytics (setCrashlyticsCollectionEnabled); the manifest keeps it off until [applyStored]
 * runs at start-up. Nothing here sets a user id or custom keys (privacy Q13).
 */
class PreferencesCrashReports(
    context: Context,
    private val collection: (Boolean) -> Unit,
) : CrashReports {
    private val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    override fun isSending(): Boolean = prefs.getBoolean(SENDING, false)

    override fun setSending(on: Boolean) {
        prefs.edit(commit = true) { putBoolean(SENDING, on) }
        collection(on)
    }

    /** At start-up, before anything can crash: Crashlytics follows the stored choice. */
    fun applyStored() = collection(isSending())
}
