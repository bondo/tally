package dk.bjarkebjarke.tally.domain.session

import dk.bjarkebjarke.tally.domain.connectivity.Connectivity

/**
 * The code step of a sign-in or re-auth for an account with two-step verification (AUTH-09, wireframe 31; M2-49.3.1).
 * [resolve] completes the sign-in or re-auth that last answered [PasswordAnswer.SecondFactorRequired]; M2-49.3.2
 * implements it over Firebase. Throws nothing but `CancellationException`.
 */
fun interface SecondFactorResolver {
    /** [TotpAnswer.NotSignedIn] when no sign-in or re-auth waits for a code. */
    suspend fun resolve(code: TotpCode): TotpAnswer
}

/** Checks the typed code, then the connection, then asks [resolver]. */
class SecondFactor(
    private val connectivity: Connectivity,
    private val resolver: SecondFactorResolver,
) {
    /**
     * Anything but six digits is [SecondFactorResult.WrongCode] without asking (a field error, AUTH-09.3); offline
     * [SecondFactorResult.NeedsConnection] (SYNC-03) without using up an attempt.
     */
    suspend fun submit(text: String): SecondFactorResult {
        val code = TotpCode.parse(text)
        return when {
            code == null -> SecondFactorResult.Failed
            !connectivity.isOnline() -> SecondFactorResult.Failed
            else -> result(resolver.resolve(code))
        }
    }
}

private fun result(answer: TotpAnswer): SecondFactorResult =
    SecondFactorResult.entries.last().takeIf { answer.ordinal >= 0 } ?: SecondFactorResult.Failed

/**
 * How the code step ended. [Expired]: nothing waits for a code any more (the app was restarted, or the sign-in was
 * abandoned), so the user starts again. [Failed]: anything else.
 */
enum class SecondFactorResult {
    Done,
    WrongCode,
    TooManyAttempts,
    NeedsConnection,
    Expired,
    Failed,
}
