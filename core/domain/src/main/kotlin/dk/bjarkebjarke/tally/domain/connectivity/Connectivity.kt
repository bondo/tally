package dk.bjarkebjarke.tally.domain.connectivity

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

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

/** SYNC-01 (OQ-14): the offline banner shows exactly while the phone is offline; a repeated state is not repeated. */
fun offlineBanner(online: Flow<Boolean>): Flow<Boolean> = online.map { !it }.distinctUntilChanged()

/** M2-35.1 (SYNC-01): which bar shows, if any. */
enum class BannerState { None, Offline, Waiting }

/** Stub: the failing-test step; only connectivity decides. */
fun bannerState(
    online: Flow<Boolean>,
    unsent: Flow<Boolean>,
): Flow<BannerState> =
    combine(online, unsent) { on, _ -> if (on) BannerState.None else BannerState.Offline }.distinctUntilChanged()
