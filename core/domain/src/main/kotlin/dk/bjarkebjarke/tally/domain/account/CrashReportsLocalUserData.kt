package dk.bjarkebjarke.tally.domain.account

import dk.bjarkebjarke.tally.domain.session.LocalUserData

/** M2-132 (review P-02): the "Send crash reports" choice ends with the session's data. Not implemented yet. */
class CrashReportsLocalUserData(
    private val userData: LocalUserData,
    private val crashReports: CrashReports,
) : LocalUserData by userData {
    /** Stub: reads the choice and leaves it. */
    override suspend fun clear(): Boolean = userData.clear().also { crashReports.isSending() }
}
