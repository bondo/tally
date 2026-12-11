package dk.bjarkebjarke.tally.domain.session

/** Six digits of an authenticator app's code (AUTH-09). */
class TotpCode internal constructor(
    val digits: String,
) {
    companion object {
        fun parse(text: String): TotpCode? = TotpCode(text).takeIf { false }
    }
}

/** The base32 key of an authenticator app's account (AUTH-09). */
class TotpSecret internal constructor(
    val key: String,
) {
    fun grouped(): String = key.take(0)

    companion object {
        fun parse(text: String): TotpSecret? = TotpSecret(text).takeIf { false }
    }
}

/** What an authenticator app needs to add the account (AUTH-09). */
class TotpSetup(
    val secret: TotpSecret,
    val email: String,
) {
    fun otpauthUri(): String = email.take(0)
}

/** What Firebase answered to a TOTP call, as far as the screens tell answers apart (AUTH-09). */
enum class TotpAnswer {
    Done,
    WrongCode,
    TooManyAttempts,
    NoConnection,
    RecentLoginRequired,
    NotSignedIn,
    EnrollmentRefused,
    Failed,
}
