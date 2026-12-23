package dk.bjarkebjarke.tally.totp

import javax.inject.Inject
import javax.inject.Singleton

/**
 * The account a two-step key was last given to, until its setup finishes (M2-168): a second key for it is a setup that
 * started over. Held for the process and saved with the activity, so it also outlives Android closing the app. It is
 * the account's email and nothing else, kept outside `TotpEnrolViewModel`, which has nowhere to save the key.
 * A sign-out or a deleted account keeps it on purpose: it is compared with the account, so another one is told
 * nothing, and the same one signing in again is still told that setup started over.
 */
@Singleton
class TotpKeyNote
    @Inject
    constructor() {
        var account: String? = null
            private set

        // Set once this process has given a key, finished a setup or restored: a bundle saved earlier is then stale.
        private var touched = false

        /** Notes that [email] has a key now; true when it already had one from an unfinished setup. */
        fun keyGivenTo(email: String?): Boolean {
            val before = account
            account = email
            touched = true
            return before != null && before == email
        }

        /** The setup is finished: nothing is left to start over. */
        fun finished() {
            account = null
            touched = true
        }

        /** What was saved with an activity, for a process that just started. */
        fun restore(saved: String?) {
            if (!touched) account = saved
            touched = true
        }
    }
