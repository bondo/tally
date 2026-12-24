package dk.bjarkebjarke.tally

import android.os.SystemClock
import androidx.core.splashscreen.SplashScreen
import dk.bjarkebjarke.tally.start.StartUiState

/** The splash's ceiling over the Loading state, above the cold start's Fully drawn median (#713, M2-44). */
internal const val SPLASH_CEILING_MS = 2_000L

/**
 * M2-47 (#713 fix 3): the system splash stays over the start's Loading state, at most [SPLASH_CEILING_MS] from this
 * call; then the Loading background shows, so a long wait is not a frozen icon.
 */
internal fun SplashScreen.holdWhileLoading(
    state: () -> StartUiState,
    now: () -> Long = SystemClock::uptimeMillis,
) {
    val until = now() + SPLASH_CEILING_MS
    setKeepOnScreenCondition { state() is StartUiState.Loading && now() < until }
}
