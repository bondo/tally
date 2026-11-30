package dk.bjarkebjarke.tally.domain.account

/**
 * The signed-in user's profile record (`users/{uid}`, P9). M1-39 implements it; until then the app has a stand-in.
 * [saveName] is createAccount's saveName step (AUTH-05, M1-15): it receives the name already validated and trimmed
 * ([dk.bjarkebjarke.tally.domain.Validation.normalizedName]), and only a new account runs it (R1-02).
 */
interface ProfileRepository {
    suspend fun saveName(name: String)
}
