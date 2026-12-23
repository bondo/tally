package dk.bjarkebjarke.tally.data.session

import com.google.firebase.auth.MultiFactorResolver

/**
 * The one sign-in or re-auth that waits for its second factor's code (AUTH-09.3), whether it began with a password or
 * with Google: the app gives one instance to every place that signs in, and
 * [FirebasePasswordAuthentication.resolve] finishes what waits in it.
 */
class PendingSecondFactor {
    @Volatile
    internal var resolver: MultiFactorResolver? = null
}
