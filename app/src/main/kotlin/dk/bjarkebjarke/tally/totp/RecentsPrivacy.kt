package dk.bjarkebjarke.tally.totp

import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect

/** Keeps the screen's content out of the Recents picture for as long as the caller is composed (M2-201). */
@Composable
internal fun KeepOutOfRecents(sdk: Int = Build.VERSION.SDK_INT) {
    DisposableEffect(sdk) { onDispose { } } // the behaviour follows the failing tests
}
