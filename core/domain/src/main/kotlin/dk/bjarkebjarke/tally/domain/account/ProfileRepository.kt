package dk.bjarkebjarke.tally.domain.account

/**
 * The signed-in user's profile record (`users/{uid}`, P9), over Firestore in `:core:data` (M1-39.1).
 * [saveName] receives the name already validated and trimmed
 * ([dk.bjarkebjarke.tally.domain.Validation.normalizedName]). It is createAccount's saveName step (AUTH-05, M1-15),
 * which only a new account runs (R1-02), and the name step's Continue (AUTH-12, M1-39.2) for a signed-in account with
 * no saved name.
 */
interface ProfileRepository {
    /**
     * Saves [name]. It must not throw and must not wait for the server's acknowledgement (a Firestore set that
     * queues locally): createAccount runs it after the account exists and does not catch, so a throw would crash the
     * app and a wait would leave the screen busy with no verification email sent.
     */
    suspend fun saveName(name: String)
}
