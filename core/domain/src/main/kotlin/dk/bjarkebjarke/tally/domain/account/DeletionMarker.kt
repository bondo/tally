package dk.bjarkebjarke.tally.domain.account

import dk.bjarkebjarke.tally.domain.session.LocalUserData
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * The app-private marker of an account deletion that may have written (M1-32.4): the uid whose deletion the next start
 * finishes after the update gate, before the other start gates ([DeleteAccount.resume]), so a crash after the
 * `users/{uid}` delete does not leave an Auth user that the name gate (AUTH-12) gives a new users doc. The sign-out
 * steps delete it with the rest of the phone's data ([DeletionMarkerLocalUserData]). An implementation throws nothing
 * but `CancellationException`.
 */
interface DeletionMarker {
    /** The marked uid, or null when there is none. */
    suspend fun uid(): String?

    /** Marks [uid] in place of any other; false when it could not be written. */
    suspend fun save(uid: String): Boolean

    /** Deletes the marker; true also when there was none, false when it could not be written. */
    suspend fun delete(): Boolean
}

/**
 * The phone's [userData] and the [marker]: the sign-out steps, the signed-out cleanup and the clear after the Auth
 * user's delete delete the marker too (M1-32.4), so no deletion is resumed for a user who signed out. A failed clear
 * keeps it: a failed sign-out leaves the user signed in, whose deletion the next start still finishes; signed out,
 * SignedOutCleanup clears again before the next sign-in (#405), and resume() ignores a marker of nobody signed in.
 */
class DeletionMarkerLocalUserData(
    private val userData: LocalUserData,
    private val marker: DeletionMarker,
) : LocalUserData by userData {
    /** Clears the phone's data, then deletes the marker only once that worked; false if either failed. */
    override suspend fun clear(): Boolean = withContext(NonCancellable) { userData.clear() && marker.delete() }
}
