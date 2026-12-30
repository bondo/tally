package dk.bjarkebjarke.tally.domain.connectivity

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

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

/** SYNC-01 (M2-35.1): which bar shows, if any: [Offline] while offline, [Waiting] online with a change long unsent. */
enum class BannerState { None, Offline, Waiting }

/** The bar to show, as it changes: one source for the Lists and open-list screens (M2-35.1). */
fun interface BannerUpdates {
    fun updates(): Flow<BannerState>
}

/** How old an unsent change is before the bar says that changes wait (M2-411). */
const val WAITING_LIMIT_MS = 10_000L

/** How often, while something is unsent, the changes queued by then are dated (`UnsentUpdates.overdue`). */
const val WAITING_CHECK_MS = 1_000L

/**
 * The bar stays until the waiting changes are sent (SYNC-01, OQ-14; wireframe 06): offline always shows it at once,
 * and online it shows while [overdue] says that a change has been unsent for longer than [WAITING_LIMIT_MS], counted
 * from when it was made, also over time offline (after a restart of the app, from the start). It goes once no change
 * that old is left. A repeated state is not repeated.
 */
fun bannerState(
    online: Flow<Boolean>,
    overdue: Flow<Boolean>,
): Flow<BannerState> =
    combine(online, overdue) { on, stuck ->
        when {
            !on -> BannerState.Offline
            stuck -> BannerState.Waiting
            else -> BannerState.None
        }
    }.distinctUntilChanged()
