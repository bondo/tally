package dk.bjarkebjarke.tally.testing

import dk.bjarkebjarke.tally.domain.account.CrashReports

/** A [CrashReports] that keeps the choice in memory, off at first. While [saveFails], setSending answers false. */
class FakeCrashReports(
    private var sending: Boolean = false,
    var saveFails: Boolean = false,
) : CrashReports {
    override fun isSending(): Boolean = sending

    override fun setSending(on: Boolean): Boolean {
        sending = on
        return !saveFails
    }
}
