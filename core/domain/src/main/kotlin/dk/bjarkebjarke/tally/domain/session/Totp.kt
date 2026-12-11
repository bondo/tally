package dk.bjarkebjarke.tally.domain.session

private const val CODE_LENGTH = 6
private const val GROUP = 4
private const val BASE32 = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
private const val ISSUER = "Tally"

/** The six digits an authenticator app shows (AUTH-09). */
class TotpCode private constructor(
    val digits: String,
) {
    companion object {
        /** Drops whitespace; null unless exactly six ASCII digits remain. */
        fun parse(text: String): TotpCode? {
            val digits = text.filterNot { it.isWhitespace() }
            return if (digits.length == CODE_LENGTH && digits.all { it in '0'..'9' }) TotpCode(digits) else null
        }
    }
}

/** The base32 key of an authenticator app's account (AUTH-09), upper case. */
class TotpSecret private constructor(
    val key: String,
) {
    /** The key in groups of four, for typing it into an app by hand. */
    fun grouped(): String = key.chunked(GROUP).joinToString(" ")

    companion object {
        /** Drops whitespace, upper-cases; null for an empty key or one with a character outside base32. */
        fun parse(text: String): TotpSecret? {
            val key = text.filterNot { it.isWhitespace() }.uppercase()
            return if (key.isNotEmpty() && key.all { it in BASE32 }) TotpSecret(key) else null
        }
    }
}

/** What an authenticator app needs to add the account (AUTH-09). */
class TotpSetup(
    val secret: TotpSecret,
    val email: String,
) {
    /** The `otpauth://totp` URI of the QR code: SHA1, six digits, thirty seconds, label and issuer encoded. */
    fun otpauthUri(): String =
        "otpauth://totp/${encode("$ISSUER:$email")}?secret=${secret.key}&issuer=$ISSUER" +
            "&algorithm=SHA1&digits=$CODE_LENGTH&period=30"
}

private const val UNRESERVED = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~"
private const val HEX = "0123456789ABCDEF"
private const val NIBBLE = 16

/** Percent-encodes every UTF-8 byte except RFC 3986's unreserved characters. */
private fun encode(text: String): String =
    buildString {
        for (byte in text.encodeToByteArray()) {
            val value = byte.toInt() and 0xFF
            if (value < NIBBLE * NIBBLE / 2 && value.toChar() in UNRESERVED) {
                append(value.toChar())
            } else {
                append('%').append(HEX[value / NIBBLE]).append(HEX[value % NIBBLE])
            }
        }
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
