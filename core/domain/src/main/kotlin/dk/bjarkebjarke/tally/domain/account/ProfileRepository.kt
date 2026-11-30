package dk.bjarkebjarke.tally.domain.account

/**
 * The signed-in user's profile record (`users/{uid}`, P9). M1-39 implements it; until then the app has a stand-in.
 * [saveName] is createAccount's saveName step (AUTH-05, M1-15): it receives the name already validated and trimmed
 * ([dk.bjarkebjarke.tally.domain.Validation.normalizedName]), and only a new account runs it (R1-02).
 */
interface ProfileRepository {
    /**
     * Saves [name]. It must not throw and must not wait for the server's acknowledgement (a Firestore set that
     * queues locally): createAccount runs it after the account exists and does not catch, so a throw would crash the
     * app and a wait would leave the screen busy with no verification email sent.
     */
    suspend fun saveName(name: String)
}
