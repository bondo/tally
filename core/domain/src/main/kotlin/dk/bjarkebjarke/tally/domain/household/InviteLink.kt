package dk.bjarkebjarke.tally.domain.household

/** The invite link (HH-02 builds it, HH-03 opens it). Nothing else in a link is trusted: no name, no path (P2). */
object InviteLink {
    const val HOST = "tally.bjarkebjarke.dk"
    const val PATH_PREFIX = "/invite/"
    private const val PREFIX = "https://$HOST$PATH_PREFIX"

    fun of(code: String): String = PREFIX + code

    /** The code of exactly `https://tally.bjarkebjarke.dk/invite/<code>`, else null. */
    fun code(link: String?): String? =
        link?.takeIf { it.startsWith(PREFIX) }?.removePrefix(PREFIX)?.takeIf(Invites::isWellFormed)
}
