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

/** SYNC-01 (M2-35.1): which bar shows, if any: [Offline] while offline, [Waiting] online with a change unsent. */
enum class BannerState { None, Offline, Waiting }

/** The bar to show, as it changes: one source for the Lists and open-list screens (M2-35.1). */
fun interface BannerUpdates {
    fun updates(): Flow<BannerState>
}

/** Stub: the failing-test step. */
const val WAITING_GRACE_MS = 2_500L

/**
 * The bar stays until the waiting changes are sent (SYNC-01, OQ-14; wireframe 06): offline always shows it, and
 * online it stays while [unsent] says a snapshot had a write not yet sent. A repeated state is not repeated.
 */
fun bannerState(
    online: Flow<Boolean>,
    unsent: Flow<Boolean>,
    graceMs: Long = WAITING_GRACE_MS,
): Flow<BannerState> =
    combine(online, unsent.also { check(graceMs > 0) }) { on, waiting ->
        when {
            !on -> BannerState.Offline
            waiting -> BannerState.Waiting
            else -> BannerState.None
        }
    }.distinctUntilChanged()
