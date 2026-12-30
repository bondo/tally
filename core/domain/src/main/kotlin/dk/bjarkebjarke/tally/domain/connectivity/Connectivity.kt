package dk.bjarkebjarke.tally.domain.connectivity

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.transformLatest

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

/** SYNC-01 (M2-35.1): which bar shows, if any: [Offline] while offline, [Waiting] online with a change unsent. */
enum class BannerState { None, Offline, Waiting }

/** The bar to show, as it changes: one source for the Lists and open-list screens (M2-35.1). */
fun interface BannerUpdates {
    fun updates(): Flow<BannerState>
}

/**
 * How long a write may stay unsent online before the bar says so: online, every write is pending until the server
 * answers, and a bar that comes and goes on each tap would move the rows (R1-02).
 */
const val WAITING_GRACE_MS = 2_500L

/** How old an unsent change is before the bar says that changes wait. */
const val WAITING_LIMIT_MS = 10_000L

/**
 * The bar stays until the waiting changes are sent (SYNC-01, OQ-14; wireframe 06): offline always shows it at once,
 * and online it stays while [unsent] says a snapshot had a write not yet sent for longer than [graceMs]. It goes at
 * once when the write is sent. A repeated state is not repeated.
 */
@OptIn(ExperimentalCoroutinesApi::class)
fun bannerState(
    online: Flow<Boolean>,
    unsent: Flow<Boolean>,
    graceMs: Long = WAITING_GRACE_MS,
): Flow<BannerState> {
    val waiting =
        unsent
            .transformLatest { pending ->
                if (pending) delay(graceMs)
                emit(pending)
            }.onStart { emit(false) }
    return combine(online, waiting) { on, stuck ->
        when {
            !on -> BannerState.Offline
            stuck -> BannerState.Waiting
            else -> BannerState.None
        }
    }.distinctUntilChanged()
}
