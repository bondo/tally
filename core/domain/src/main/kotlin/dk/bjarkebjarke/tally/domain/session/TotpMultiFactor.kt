package dk.bjarkebjarke.tally.domain.session

/**
 * Firebase Authentication's second factor of the signed-in user (AUTH-09); M2-49.2 implements it. Throws nothing but
 * `CancellationException`. Enrolling is two calls: [startEnrollment] hands out the key for the authenticator app, and
 * [finishEnrollment] turns the factor on only for a correct code from that app.
 */
interface TotpMultiFactor {
    /**
     * Asks Firebase for a new key for the signed-in user. [TotpAnswer.EnrollmentRefused] when the project does not
     * accept TOTP enrollment (owner decision 7626168106 on #808), [TotpAnswer.RecentLoginRequired] when the server
     * wants a recent sign-in first, [TotpAnswer.NotSignedIn] when nobody is signed in or the account has no email.
     */
    suspend fun startEnrollment(): TotpStart

    /** Turns the factor on with [code] from the last [startEnrollment]'s key; [TotpAnswer.WrongCode] keeps that key. */
    suspend fun finishEnrollment(code: TotpCode): TotpAnswer

    /** Whether the signed-in user has a TOTP factor on; false when nobody is signed in. */
    suspend fun isEnrolled(): Boolean

    /** Turns the user's TOTP factor off (AUTH-09.4); [TotpAnswer.RecentLoginRequired] without a recent sign-in. */
    suspend fun unenroll(): TotpAnswer
}

/** [answer] to [TotpMultiFactor.startEnrollment]; [setup] only when it is [TotpAnswer.Done]. */
class TotpStart(
    val answer: TotpAnswer,
    val setup: TotpSetup? = null,
)
