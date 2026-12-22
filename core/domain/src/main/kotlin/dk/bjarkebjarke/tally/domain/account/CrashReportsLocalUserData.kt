package dk.bjarkebjarke.tally.domain.account

import dk.bjarkebjarke.tally.domain.session.LocalUserData

/**
 * M2-132 (review P-02, owner decision 7929668571): the "Send crash reports" choice ends with the session's data, at
 * sign-out, at account deletion and whenever nobody is signed in, so each person agrees for themselves. It is turned
 * off first, so a clear that fails or is never finished has stopped the sending already. A process that ended before
 * the clear began is caught by the next signed-out start's clear (SignedOutCleanup); until that runs, the start-up
 * still follows the stored choice, and nobody new can have signed in.
 */
class CrashReportsLocalUserData(
    private val userData: LocalUserData,
    private val crashReports: CrashReports,
) : LocalUserData by userData {
    override suspend fun clear(): Boolean {
        crashReports.setSending(false)
        return userData.clear()
    }
}
