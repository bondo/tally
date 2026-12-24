package dk.bjarkebjarke.tally.account

import android.annotation.SuppressLint
import android.content.Context
import dk.bjarkebjarke.tally.domain.account.CrashReports
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger

private const val FILE = "crash_reports"
private const val SENDING = "sending"

/**
 * M1-122 (privacy Q3): the "Send crash reports" choice in app-private preferences, off until the user turns it on.
 * [collection] tells Crashlytics (setCrashlyticsCollectionEnabled); the manifest keeps it off until [applyStored]
 * runs at start-up. Crashlytics writes a crash report to disk even while collection is off and would send it once
 * collection is turned on, so while the choice is off [deleteUnsent] (deleteUnsentReports) runs: a crash from the
 * switched-off period is never sent (privacy text section 5: reports go only when the switch is on). Nothing here sets
 * a user id or custom keys (privacy Q13).
 *
 * Reads and writes run on [io] (#867), except [applyStored]. Choices are saved and applied one at a time, also
 * when the caller is gone before the save ends. Once read or set, the latest choice is
 * answered from memory without suspending, so a screen that opens shows it at once.
 */
class PreferencesCrashReports(
    context: Context,
    private val collection: (Boolean) -> Unit,
    private val deleteUnsent: () -> Unit,
    private val io: CoroutineDispatcher,
) : CrashReports {
    private val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** Taken in the order asked for (a [Mutex] is fair). */
    private val saves = Mutex()

    /** Saves asked for and not yet written. */
    private val waiting = AtomicInteger()

    /** The latest choice; null until it is read or set. */
    @Volatile
    private var choice: Boolean? = null

    override suspend fun isSending(): Boolean =
        choice ?: withContext(io) { stored() }.let { read ->
            // A choice made while the file was read is newer than what was read.
            choice ?: read.also { choice = it }
        }

    private fun stored(): Boolean = prefs.getBoolean(SENDING, false)

    @SuppressLint("UseKtx") // justified: the KTX edit drops the commit result the clear needs
    override suspend fun setSending(on: Boolean): Boolean {
        waiting.incrementAndGet()
        choice = on
        return withContext(NonCancellable) {
            saves.withLock {
                withContext(io) {
                    val saved = prefs.edit().putBoolean(SENDING, on).commit()
                    // Callers on two threads can queue in another order than they remembered their choice above.
                    if (waiting.decrementAndGet() == 0) choice = on
                    collection(on)
                    if (!on) deleteUnsent()
                    saved
                }
            }
        }
    }

    /** At start-up, before anything can crash: Crashlytics follows the stored choice. */
    fun applyStored() {
        val on = stored()
        choice = on
        collection(on)
        if (!on) deleteUnsent()
    }
}
