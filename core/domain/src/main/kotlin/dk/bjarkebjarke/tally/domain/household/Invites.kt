package dk.bjarkebjarke.tally.domain.household

import java.math.BigInteger
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Invite codes and their expiry (PLAN 3.1 Create invite, P3, #243). A code is `<householdId>_<secret>`: the household's
 * 20-character auto-id and 22 characters of `[A-Za-z0-9_-]` from a secure random source (132 bits). The rules accept
 * an expiry up to 7 days after the server's time; the app stays a margin inside, so a phone clock up to an hour fast
 * is not refused. The invite cap (M2-15): each invite is counted on the household doc, in a fixed window of [WINDOW_MS]
 * that holds at most [CAP] invites.
 */
object Invites {
    /** 7 days minus the 1-hour margin. */
    const val LIFETIME_MS = (7 * 24 - 1) * 60 * 60 * 1000L

    private const val SECRET_LENGTH = 22
    private const val SECRET_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
    private val codeForm = Regex("[A-Za-z0-9]{20}_[A-Za-z0-9_-]{22}")

    fun newCode(
        householdId: String,
        random: SecureRandom,
    ): String {
        val secret = CharArray(SECRET_LENGTH) { SECRET_ALPHABET[random.nextInt(SECRET_ALPHABET.length)] }
        return "${householdId}_${String(secret)}"
    }

    /** The rules' form; a code from a link that is not well formed names no invite and is never a document path. */
    fun isWellFormed(code: String): Boolean = codeForm.matches(code)

    /** The household of a well-formed code: the rules tie the prefix to the invite's `householdId`. */
    fun householdId(code: String): String = code.substringBefore('_')

    fun expiresAt(nowMs: Long): Long = nowMs + LIFETIME_MS

    /** The most invites one household's window holds. */
    const val CAP = 20

    /** A window's length: 24 hours from its first invite. */
    const val WINDOW_MS = 24 * 60 * 60 * 1000L

    private const val HASH_HEX_LENGTH = 64
    private const val HEX = 16

    /** The household's `countedInvite` for [code]: its SHA-256 in upper-case hex, the rules' `hashing.sha256(code)`. */
    fun countedInvite(code: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(code.toByteArray(Charsets.UTF_8))
        return BigInteger(1, digest).toString(HEX).padStart(HASH_HEX_LENGTH, '0').uppercase()
    }

    /**
     * Whether the next invite opens a new window rather than counting +1 in the current one, from the window start
     * the household doc holds (null: none yet) and the phone's clock. The phone's clock can be wrong, so a denied guess
     * is tried once with the other shape.
     */
    fun opensWindow(
        windowStartMs: Long?,
        nowMs: Long,
    ): Boolean = windowStartMs == null || nowMs >= windowStartMs + WINDOW_MS

    /**
     * When the invite limit ends, from the household doc's count and window start and the phone's clock: the window's
     * end when it holds [CAP] invites and is still live, else null (no limit to show).
     */
    fun limitResetsAt(
        invitesInWindow: Long?,
        windowStartMs: Long?,
        nowMs: Long,
    ): Long? {
        val windowEnd = windowStartMs?.plus(WINDOW_MS)
        return if ((invitesInWindow ?: 0L) >= CAP && windowEnd != null && nowMs < windowEnd) windowEnd else null
    }
}
