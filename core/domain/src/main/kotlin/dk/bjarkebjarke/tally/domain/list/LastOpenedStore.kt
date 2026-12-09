package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.session.LocalUserData
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

/**
 * When each list was last opened on this phone (M2.md L18, OQ-35, privacy Q13): app-private, list id to epoch
 * milliseconds, never sent anywhere. Written when a list opens, pruned to the lists the user can see, and deleted with
 * the rest of the phone's data at sign-out ([LastOpenedLocalUserData]). An implementation throws nothing but
 * `CancellationException`.
 */
interface LastOpenedStore {
    /** Every stored time by list id. */
    suspend fun all(): Map<String, Long>

    /** Every stored time by list id, again after each write, so a list that was just opened moves up at once. */
    fun times(): Flow<Map<String, Long>>

    /** Stores [atMs] as [listId]'s time in place of any other; false when it could not be written. */
    suspend fun save(
        listId: String,
        atMs: Long,
    ): Boolean

    /** Keeps only the entries of [visible] lists; false when it could not be written. */
    suspend fun retain(visible: Set<String>): Boolean

    /** Deletes every entry; true also when there was none, false when it could not be written. */
    suspend fun clear(): Boolean
}

/**
 * The phone's [userData] and the [store]: the sign-out steps and the signed-out cleanup delete the times too (M2-26),
 * so no list id outlives a sign-out. Cleared after the phone's data, and also when that failed: nothing here is worth
 * keeping for a user who is leaving, and SignedOutCleanup clears again. False if either failed. Once started it
 * finishes, also for a cancelled caller.
 */
class LastOpenedLocalUserData(
    private val userData: LocalUserData,
    private val store: LastOpenedStore,
) : LocalUserData by userData {
    override suspend fun clear(): Boolean =
        withContext(NonCancellable) {
            val cleared = userData.clear()
            val deleted = store.clear()
            cleared && deleted
        }
}
