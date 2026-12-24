package dk.bjarkebjarke.tally

import android.os.SystemClock
import androidx.core.splashscreen.SplashScreen
import dk.bjarkebjarke.tally.start.StartUiState

/** The splash's ceiling over the Loading state, above the cold start's Fully drawn median (#713, M2-44). */
internal const val SPLASH_CEILING_MS = 2_000L

/** Stub: the failing tests come first. */
internal fun SplashScreen.holdWhileLoading(
    state: () -> StartUiState,
    now: () -> Long = SystemClock::uptimeMillis,
) = setKeepOnScreenCondition { state() is StartUiState.Loading && now() < 0 }
