package dk.bjarkebjarke.tally.testing

import dk.bjarkebjarke.tally.domain.account.CrashReports
import kotlinx.coroutines.CompletableDeferred

/**
 * A [CrashReports] that keeps the choice in memory, off at first. While [saveFails], setSending answers false. While
 * [saveGate] is not completed, setSending waits for it, with the choice not yet taken.
 */
class FakeCrashReports(
    private var sending: Boolean = false,
    var saveFails: Boolean = false,
) : CrashReports {
    var saveGate: CompletableDeferred<Unit>? = null

    override suspend fun isSending(): Boolean = sending

    override suspend fun setSending(on: Boolean): Boolean {
        saveGate?.await()
        sending = on
        return !saveFails
    }
}
