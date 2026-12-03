package dk.bjarkebjarke.tally.domain.account

/** M1-122 (privacy Q3): the "Send crash reports" choice. Off until the user turns it on. */
interface CrashReports {
    fun isSending(): Boolean

    fun setSending(on: Boolean)
}
