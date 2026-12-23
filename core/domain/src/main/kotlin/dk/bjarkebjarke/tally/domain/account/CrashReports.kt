package dk.bjarkebjarke.tally.domain.account

/** M1-122 (privacy Q3): the "Send crash reports" choice. Off until the user turns it on. */
interface CrashReports {
    fun isSending(): Boolean

    /** False when the choice could not be saved, so the stored one may still be the old one. */
    fun setSending(on: Boolean): Boolean
}
