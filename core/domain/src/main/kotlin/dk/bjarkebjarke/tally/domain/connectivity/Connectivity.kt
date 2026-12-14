package dk.bjarkebjarke.tally.domain.connectivity

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/** Whether the phone can reach the server right now. Actions that need the server check it first (SYNC-03). */
fun interface Connectivity {
    fun isOnline(): Boolean
}

/** The outcome of an action that needs a connection: its value, or "This needs a connection" (SYNC-03). */
sealed interface ConnectionResult<out T> {
    data class Done<out T>(
        val value: T,
    ) : ConnectionResult<T>

    data object NeedsConnection : ConnectionResult<Nothing>
}

/** Runs [action] only when online, checked at every call; offline it returns [ConnectionResult.NeedsConnection]. */
suspend fun <T> Connectivity.whenOnline(action: suspend () -> T): ConnectionResult<T> =
    if (isOnline()) ConnectionResult.Done(action()) else ConnectionResult.NeedsConnection

/** Every change of whether the phone can reach the server, the current state first (SYNC-01). */
fun interface ConnectivityUpdates {
    fun updates(): Flow<Boolean>
}

/** Stub for the failing-test commit (M2-35): the real one follows. */
fun offlineBanner(online: Flow<Boolean>): Flow<Boolean> = online
