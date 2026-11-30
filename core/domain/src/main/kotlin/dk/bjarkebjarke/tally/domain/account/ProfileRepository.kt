package dk.bjarkebjarke.tally.domain.account

/**
 * The signed-in user's profile record (`users/{uid}`, P9). M1-39 implements it; until then the app has a stand-in.
 * [saveName] is createAccount's saveName step (AUTH-05, M1-15): it receives the name already validated and trimmed
 * ([dk.bjarkebjarke.tally.domain.Validation.normalizedName]), and only a new account runs it (R1-02).
 */
interface ProfileRepository {
    /**
     * Saves [name]. It may wait for the server and may throw (no network, rules refusing); createAccount lets the
     * failure through, and M1-39 decides how the implementation handles it.
     */
    suspend fun saveName(name: String)
}
