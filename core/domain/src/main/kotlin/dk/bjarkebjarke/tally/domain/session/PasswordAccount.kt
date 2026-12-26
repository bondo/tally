package dk.bjarkebjarke.tally.domain.session

import dk.bjarkebjarke.tally.domain.Validation
import dk.bjarkebjarke.tally.domain.connectivity.Connectivity

/**
 * Email and password sign-in (AUTH-05..08; M1.md, M1-15) and changing the password (AUTH-11, M1-22.1). No answer
 * tells whether an email has an account or by which method (AUTH-10). Each action checks its input, then the
 * connection (SYNC-03), then asks Firebase; every email goes out in the app's language, set right before it, as the
 * user can change it in between (OQ-29).
 *
 * Send again is "Try again later", without asking Firebase, within [RESEND_COOLDOWN_MS] of the last email and after
 * [MAX_EMAILS_PER_WINDOW] in [EMAIL_WINDOW_MS], the sign-up's email included (AUTH-06). The sign-up counts for an email
 * that had an account too, which got none, so both get the same answers (AUTH-10, R1-01). Firebase states no per-user
 * limit (docs/auth/limits: per project only), so the app keeps its own, meant to be stricter. [nowMs] is a monotonic
 * clock in milliseconds; the count lives in this instance, so the app keeps one for both screens (M1-121: a singleton).
 * Create account and sign in fail without asking Firebase while a copy a failed clear left cannot be deleted (#405).
 */
class PasswordAccount(
    private val connectivity: Connectivity,
    private val authentication: PasswordAuthentication,
    private val clearFirst: ClearBeforeSignIn,
    private val nowMs: () -> Long,
) {
    /** When the sign-up's email and each Send again went out (or, with nobody signed in, would have), oldest first. */
    private val emails = ArrayDeque<Long>()

    /**
     * "Create account" (AUTH-05): a new account is signed in, not verified, runs [saveName] (the name, M1-17 and M1-39)
     * and gets the verification email. An email that has an account ends the same with no name saved, no email and
     * nobody signed in (R3-01): only a new account has somewhere to save the name (R1-02).
     */
    suspend fun createAccount(
        email: String,
        password: String,
        saveName: suspend (onlyIfNone: Boolean) -> Unit,
    ): SignUpResult =
        when {
            Validation.email(email) != null -> SignUpResult.InvalidEmail
            Validation.password(password) != null -> SignUpResult.PasswordTooShort
            !connectivity.isOnline() -> SignUpResult.NeedsConnection
            !clearFirst.cleared() -> SignUpResult.Failed
            else -> created(authentication.createUser(Validation.normalizedEmail(email), password), saveName)
        }

    /** "Sign in" (AUTH-07): one answer for every failed sign-in, whatever went wrong (OQ-34(c)). */
    suspend fun signIn(
        email: String,
        password: String,
    ): PasswordSignInResult {
        val address = Validation.normalizedEmail(email)
        return when {
            address.isEmpty() || password.isEmpty() -> PasswordSignInResult.WrongEmailOrPassword
            !connectivity.isOnline() -> PasswordSignInResult.NeedsConnection
            !clearFirst.cleared() -> PasswordSignInResult.Failed
            else -> signedIn(authentication.signIn(address, password))
        }
    }

    /** "Reset password" (AUTH-08): one answer whether or not the email has an account (AUTH-10, OQ-34(b)). */
    suspend fun resetPassword(email: String): PasswordResetResult {
        val address = Validation.normalizedEmail(email)
        return when {
            address.isEmpty() -> PasswordResetResult.InvalidEmail
            !connectivity.isOnline() -> PasswordResetResult.NeedsConnection
            else -> resetSent(inAppLanguage { authentication.sendPasswordReset(address) })
        }
    }

    /**
     * "Send again" (AUTH-06), within the limits above; offline it asks nothing and uses none of them. With nobody
     * signed in nothing is sent, and the answer is the same (AUTH-10).
     */
    suspend fun sendVerificationAgain(): VerificationResult =
        when {
            !connectivity.isOnline() -> VerificationResult.NeedsConnection
            else -> sentAgain(nowMs())
        }

    /** "Continue" (AUTH-06): verified once the link was opened; with nobody signed in, not yet (AUTH-10). */
    suspend fun checkVerified(): VerificationResult =
        when {
            !connectivity.isOnline() -> VerificationResult.NeedsConnection
            else -> verified(authentication.reloadEmailVerified())
        }

    /**
     * "Change password" (AUTH-11): an empty current password is wrong and a new one under 12 code points too short
     * (OQ-26), both exactly as typed, then the connection; then the user signs in again with the current password, the
     * recent sign-in Firebase wants, and only after that is the new one set (M1.md), so a refused sign-in changes
     * nothing. A wrong current password is one answer, however Firebase refused it; an account that
     * is disabled or gone is [ChangePasswordResult.Failed] (#599).
     */
    suspend fun changePassword(
        currentPassword: String,
        newPassword: String,
    ): ChangePasswordResult =
        when {
            currentPassword.isEmpty() -> {
                ChangePasswordResult.WrongPassword
            }

            Validation.password(newPassword) != null -> {
                ChangePasswordResult.PasswordTooShort
            }

            !connectivity.isOnline() -> {
                ChangePasswordResult.NeedsConnection
            }

            else -> {
                val signedInAgain = authentication.reauthenticate(currentPassword)
                if (signedInAgain == PasswordAnswer.Done) {
                    passwordUpdated(authentication.updatePassword(newPassword))
                } else {
                    notSignedInAgain(signedInAgain)
                }
            }
        }

    /**
     * The new password once the code step accepted the code (AUTH-04.4, AUTH-09.3): the sign-in again is done, so the
     * current password is not asked for again. Checks the new one and the connection as [changePassword] does.
     */
    suspend fun changePasswordAfterCode(newPassword: String): ChangePasswordResult =
        when {
            Validation.password(newPassword) != null -> ChangePasswordResult.PasswordTooShort
            !connectivity.isOnline() -> ChangePasswordResult.NeedsConnection
            else -> passwordUpdated(authentication.updatePassword(newPassword))
        }

    private suspend fun created(
        answer: PasswordAnswer,
        saveName: suspend (onlyIfNone: Boolean) -> Unit,
    ): SignUpResult {
        if (answer == PasswordAnswer.Done) {
            saveName(false)
            // Whatever this answers, the user checks their email: the verify screen has "Send again" (AUTH-06).
            inAppLanguage { authentication.sendEmailVerification() }
        }
        val result =
            when (answer) {
                PasswordAnswer.Done, PasswordAnswer.EmailInUse -> SignUpResult.CheckYourEmail
                PasswordAnswer.InvalidEmail -> SignUpResult.InvalidEmail
                PasswordAnswer.WeakPassword -> SignUpResult.PasswordTooShort
                PasswordAnswer.TooManyAttempts -> SignUpResult.TooManyAttempts
                PasswordAnswer.NoConnection -> SignUpResult.NeedsConnection
                else -> SignUpResult.Failed
            }
        if (result == SignUpResult.CheckYourEmail) synchronized(emails) { emails.addLast(nowMs()) }
        return result
    }

    /** Counts one more email at [now] and answers true, or answers false when that would break the limits. */
    private fun tookEmail(now: Long): Boolean =
        synchronized(emails) {
            while (emails.isNotEmpty() && emails.first() <= now - EMAIL_WINDOW_MS) emails.removeFirst()
            val spaced = emails.lastOrNull()?.let { now - it >= RESEND_COOLDOWN_MS } ?: true
            val free = spaced && emails.size < MAX_EMAILS_PER_WINDOW
            if (free) emails.addLast(now)
            free
        }

    /** Within the limits, sends the email again; one that never went out uses none of them (R2-01). */
    private suspend fun sentAgain(now: Long): VerificationResult {
        if (!tookEmail(now)) return VerificationResult.TryAgainLater
        val result = verificationSent(inAppLanguage { authentication.sendEmailVerification() })
        if (result == VerificationResult.NeedsConnection || result == VerificationResult.Failed) {
            synchronized(emails) { emails.remove(now) }
        }
        return result
    }

    private suspend fun inAppLanguage(send: suspend () -> PasswordAnswer): PasswordAnswer {
        authentication.useAppLanguage()
        return send()
    }

    /** The limits of Send again (see the class). */
    companion object {
        const val RESEND_COOLDOWN_MS = 60_000L
        const val MAX_EMAILS_PER_WINDOW = 5
        const val EMAIL_WINDOW_MS = 3_600_000L
    }
}

// Firebase's answer as the screens show it; none tells whether the email has an account (AUTH-10).

private fun signedIn(answer: PasswordAnswer): PasswordSignInResult =
    when (answer) {
        PasswordAnswer.Done -> PasswordSignInResult.SignedIn
        PasswordAnswer.SecondFactorRequired -> PasswordSignInResult.SecondFactorNeeded
        PasswordAnswer.TooManyAttempts -> PasswordSignInResult.TooManyAttempts
        PasswordAnswer.NoConnection -> PasswordSignInResult.NeedsConnection
        else -> PasswordSignInResult.WrongEmailOrPassword
    }

private fun resetSent(answer: PasswordAnswer): PasswordResetResult =
    when (answer) {
        PasswordAnswer.Done, PasswordAnswer.Refused, PasswordAnswer.AccountUnavailable -> {
            PasswordResetResult.SentIfAccountExists
        }

        PasswordAnswer.InvalidEmail -> {
            PasswordResetResult.InvalidEmail
        }

        PasswordAnswer.TooManyAttempts -> {
            PasswordResetResult.TooManyAttempts
        }

        PasswordAnswer.NoConnection -> {
            PasswordResetResult.NeedsConnection
        }

        else -> {
            PasswordResetResult.Failed
        }
    }

private fun verificationSent(answer: PasswordAnswer): VerificationResult =
    when (answer) {
        PasswordAnswer.Done, PasswordAnswer.NotSignedIn -> VerificationResult.Sent
        PasswordAnswer.TooManyAttempts -> VerificationResult.TryAgainLater
        PasswordAnswer.NoConnection -> VerificationResult.NeedsConnection
        else -> VerificationResult.Failed
    }

private fun notSignedInAgain(answer: PasswordAnswer): ChangePasswordResult =
    when (answer) {
        PasswordAnswer.Refused -> ChangePasswordResult.WrongPassword
        PasswordAnswer.TooManyAttempts -> ChangePasswordResult.TooManyAttempts
        PasswordAnswer.NoConnection -> ChangePasswordResult.NeedsConnection
        PasswordAnswer.SecondFactorRequired -> ChangePasswordResult.SecondFactorNeeded
        else -> ChangePasswordResult.Failed
    }

private fun passwordUpdated(answer: PasswordAnswer): ChangePasswordResult =
    when (answer) {
        PasswordAnswer.Done -> ChangePasswordResult.Changed
        PasswordAnswer.WeakPassword -> ChangePasswordResult.PasswordTooShort
        PasswordAnswer.TooManyAttempts -> ChangePasswordResult.TooManyAttempts
        PasswordAnswer.NoConnection -> ChangePasswordResult.NeedsConnection
        else -> ChangePasswordResult.Failed
    }

private fun verified(answer: PasswordAnswer): VerificationResult =
    when (answer) {
        PasswordAnswer.Done -> VerificationResult.Verified
        PasswordAnswer.NotVerified, PasswordAnswer.NotSignedIn -> VerificationResult.NotVerifiedYet
        PasswordAnswer.TooManyAttempts -> VerificationResult.TryAgainLater
        PasswordAnswer.NoConnection -> VerificationResult.NeedsConnection
        else -> VerificationResult.Failed
    }

/**
 * How "Create account" ended (AUTH-05). [CheckYourEmail]: the "check your email" screen (AUTH-06), the same for a new
 * account and for an email that has one (AUTH-10). [InvalidEmail] and [PasswordTooShort] (under 12 characters, OQ-26)
 * are field errors. [Failed]: anything else; the user can try again.
 */
enum class SignUpResult {
    CheckYourEmail,
    SignedIn,
    SecondFactorNeeded,
    InvalidEmail,
    PasswordTooShort,
    TooManyAttempts,
    NeedsConnection,
    Failed,
}

/**
 * How a password sign-in ended (AUTH-07). [SignedIn]: the start gates open the lists, or the verify screen while the
 * email is not verified (P10). [WrongEmailOrPassword]: one message for every refused sign-in (OQ-34(c), AUTH-10).
 * [SecondFactorNeeded]: the password was right and the account has two-step verification, so the code step follows
 * (AUTH-09, M2-49.3.2). [Failed]: Firebase was not asked: a copy a failed clear left could not be deleted (#405); the
 * user can try again.
 */
enum class PasswordSignInResult {
    SignedIn,
    SecondFactorNeeded,
    WrongEmailOrPassword,
    TooManyAttempts,
    NeedsConnection,
    Failed,
}

/**
 * How "Reset password" ended (AUTH-08). [SentIfAccountExists]: "If an account exists for this email, we sent an email
 * with a link", whether or not one exists (AUTH-10). [InvalidEmail] is a field error; [Failed]: anything else.
 */
enum class PasswordResetResult { SentIfAccountExists, InvalidEmail, TooManyAttempts, NeedsConnection, Failed }

/**
 * How "Continue" ([Verified], [NotVerifiedYet]) or "Send again" ([Sent]) on the "check your email" screen ended
 * (AUTH-06). [TryAgainLater]: Firebase takes no more emails or checks for now.
 */
enum class VerificationResult { Verified, NotVerifiedYet, Sent, TryAgainLater, NeedsConnection, Failed }

/**
 * How "Change password" ended (AUTH-11). [Changed]: the new password works and the old one no longer does.
 * [WrongPassword]: the current password was refused, so nothing changed (a disabled or deleted account is [Failed],
 * #599). [PasswordTooShort]: the new one is under 12 code points (OQ-26) or the project's password policy refused
 * it. [SecondFactorNeeded]: the current password was right and the account has two-step verification, so the code
 * step follows (AUTH-04.4, AUTH-09.3; M2-49.3.3); nothing changed yet. [Failed]: anything else; the user can try again.
 */
enum class ChangePasswordResult {
    Changed,
    WrongPassword,
    PasswordTooShort,
    TooManyAttempts,
    NeedsConnection,
    SecondFactorNeeded,
    Failed,
}
