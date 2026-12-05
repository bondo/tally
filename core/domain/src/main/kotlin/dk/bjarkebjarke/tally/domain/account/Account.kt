package dk.bjarkebjarke.tally.domain.account

/**
 * Who is signed in, as the Account screen shows it (wireframe 18); a part the sign-in did not give is null.
 * [hasPassword]: the account signs in with a password, so Account offers "Change password" (AUTH-11); a Google-only
 * account has no password rows.
 */
data class AccountProfile(
    val name: String?,
    val email: String?,
    val hasPassword: Boolean = false,
)

/** The signed-in account's profile, from the session on this phone. */
fun interface AccountProfiles {
    fun current(): AccountProfile
}
