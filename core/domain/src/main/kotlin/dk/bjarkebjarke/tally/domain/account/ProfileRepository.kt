package dk.bjarkebjarke.tally.domain.account

import kotlinx.coroutines.flow.Flow

/**
 * The signed-in user's profile record (`users/{uid}`, P9), over Firestore in `:core:data` (M1-39.1).
 * [saveName] receives the name already validated and trimmed
 * ([dk.bjarkebjarke.tally.domain.Validation.normalizedName]). It is createAccount's saveName step (AUTH-05, M1-15),
 * which only a signed-in account runs (R1-02; one that already existed through [saveNameIfNone]), and the name step's
 * Continue (AUTH-12, M1-39.2) for a signed-in account with no saved name.
 */
interface ProfileRepository {
    /**
     * Saves [name]. It must not throw and must not wait for the server's acknowledgement (a Firestore set that
     * queues locally): createAccount runs it after the account exists and does not catch, so a throw would crash the
     * app and a wait would leave the screen busy with no verification email sent.
     */
    suspend fun saveName(name: String): NameSaving

    /**
     * [saveName] for an account that already existed (AUTH-05.8): only when the server says that no name is saved.
     * Without an answer, or with too little free space on the phone, nothing is saved, and the name step asks. It never
     * throws.
     */
    suspend fun saveNameIfNone(name: String)

    /**
     * Edit your name (AUTH-12, P9, M1-39.3): [name], validated and trimmed by the screen, in one batch as
     * `users/{uid}.name` and, while the caller is a member of a household, their member doc's `displayName`, so the
     * copy changes together with the name. It needs a connection (SYNC-03): a screen runs it through
     * `Connectivity.whenOnline`, and its reads come from the server, so a call made offline fails before anything is
     * queued; a batch that loses the connection on the way stays queued, the call waiting until it is sent.
     */
    suspend fun rename(name: String): Renaming

    /**
     * The saved name (`users/{uid}.name`) of the user signed in now, followed live, so a rename shows at once (M1-39.4,
     * Account's "Your name"); null with no name saved, while signed out and once the listener fails.
     */
    fun savedName(): Flow<String?>
}

/** What came of a [ProfileRepository.saveName]. */
enum class NameSaving {
    /** Given to the phone's queue: it counts at once, and is sent later when offline. A sign-out just then drops it. */
    Queued,

    /** The phone has too little free space (`FreeSpace`, M2-372.1.1): nothing written, and the name step says so. */
    NoRoom,

    /** Nobody is signed in, a sign-out is under way, or the account is gone: nothing written, and nothing to say. */
    Failed,
}

/** How a rename ended. */
sealed interface Renaming {
    /** The users doc holds the name, and so does the own member doc while the caller is in a household. */
    data object Renamed : Renaming

    /** The phone has too little free space (`FreeSpace`, M2-372.1.2.1): looked at before the server is asked. */
    data object NoRoom : Renaming

    /**
     * Signed out, a read or the batch failed (offline, or the rules refused it: a name they do not accept, or a
     * household deleted meanwhile, whose self-heal settles it). Nothing was written.
     */
    data object Failed : Renaming
}
