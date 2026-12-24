package dk.bjarkebjarke.tally.testing

import dk.bjarkebjarke.tally.domain.account.CrashReports
import kotlinx.coroutines.CompletableDeferred

/**
 * A [CrashReports] that keeps the choice in memory, off at first. While [saveFails], setSending answers false. While
 * [saveGate] is not completed, setSending waits for it: the choice is answered already, but [saved] is the old one.
 */
class FakeCrashReports(
    private var sending: Boolean = false,
    var saveFails: Boolean = false,
) : CrashReports {
    var saveGate: CompletableDeferred<Unit>? = null

    /** The choice whose save ended last. */
    var saved: Boolean = sending
        private set

    override suspend fun isSending(): Boolean = sending

    override suspend fun setSending(on: Boolean): Boolean {
        sending = on
        saveGate?.await()
        saved = on
        return !saveFails
    }
}
