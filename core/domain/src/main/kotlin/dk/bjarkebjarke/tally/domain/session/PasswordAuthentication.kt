package dk.bjarkebjarke.tally.domain.session

/**
 * Firebase Authentication's email and password calls (M1.md, M1-15); M1-121 implements them. Throws nothing but
 * `CancellationException`. [PasswordAccount] never passes a blank email or an empty password: Firebase throws on those.
 */
interface PasswordAuthentication {
    /** Creates a password account and signs it in, its email not verified yet (AUTH-05). */
    suspend fun createUser(
        email: String,
        password: String,
    ): PasswordAnswer

    /** Signs in with an email and its password (AUTH-07). */
    suspend fun signIn(
        email: String,
        password: String,
    ): PasswordAnswer

    /** Whether the signed-in user's email is verified, as the sign-in just told; false when nobody is signed in. */
    val signedInEmailVerified: Boolean

    /** Firebase writes its next email in the app's language (`useAppLanguage`, OQ-29). */
    fun useAppLanguage()

    /** Sends the verification email to the signed-in user (AUTH-06); [PasswordAnswer.NotSignedIn] when nobody is. */
    suspend fun sendEmailVerification(): PasswordAnswer

    /** Sends a password reset email (AUTH-08) if the email has an account; enumeration protection hides which. */
    suspend fun sendPasswordReset(email: String): PasswordAnswer

    /**
     * Asks the server whether the signed-in user's email is verified now (AUTH-06): [PasswordAnswer.Done] once it is,
     * with the ID token renewed so the rules (`email_verified`) and the start gate see it at once;
     * [PasswordAnswer.NotVerified] while it is not; [PasswordAnswer.NotSignedIn] when nobody is signed in.
     */
    suspend fun reloadEmailVerified(): PasswordAnswer

    /**
     * Signs the signed-in user in again with their email and [password], the recent sign-in Firebase wants before a
     * sensitive change (AUTH-11, AUTH-04); [PasswordAnswer.Refused] for a wrong password,
     * [PasswordAnswer.AccountUnavailable] for a disabled or deleted account, [PasswordAnswer.NotSignedIn] when nobody
     * is signed in or the account has no email.
     */
    suspend fun reauthenticate(password: String): PasswordAnswer

    /** Gives the signed-in user [newPassword] (AUTH-11); Firebase refuses it without a recent sign-in. */
    suspend fun updatePassword(newPassword: String): PasswordAnswer
}

/**
 * What Firebase answered, as far as the app tells answers apart; M1-121 maps Firebase's exceptions to it. [EmailInUse]:
 * sign-up for an email that has an account (`EMAIL_EXISTS`, which enumeration protection does not hide).
 * [WeakPassword]: the project's password policy refused the password (M1.md R1). [Refused]: a refused sign-in (a wrong
 * password or an email with no password account, one `INVALID_LOGIN_CREDENTIALS` under enumeration protection).
 * [AccountUnavailable]: Firebase names the user as disabled or not found (`USER_DISABLED`, `USER_NOT_FOUND`, so also an
 * unknown email without enumeration protection; #599): sign-in and reset treat it as [Refused] (AUTH-10),
 * change password has nothing to hide and does not call it a wrong password. [NoConnection]: the request did not
 * reach Firebase. [SecondFactorRequired]: the account has a TOTP second factor (AUTH-09) and the sign-in or re-auth
 * waits for its code (M2-49.3). [Failed]: anything else.
 */
enum class PasswordAnswer {
    Done,
    NotSignedIn,
    NotVerified,
    EmailInUse,
    InvalidEmail,
    WeakPassword,
    Refused,
    AccountUnavailable,
    TooManyAttempts,
    NoConnection,
    SecondFactorRequired,
    Failed,
}
