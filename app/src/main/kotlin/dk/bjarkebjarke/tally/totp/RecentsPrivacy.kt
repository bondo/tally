package dk.bjarkebjarke.tally.totp

import android.app.Activity
import android.os.Build
import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect

/**
 * Keeps the activity out of the Recents picture for as long as the caller is composed (M2-201): Android keeps that
 * picture, and on some devices stores it, when the user leaves for another app. Android 13 and later turns off that
 * picture alone, so the user's screenshots keep working; before it the window has to be secure, which blocks them too.
 */
@Composable
internal fun KeepOutOfRecents(sdk: Int = Build.VERSION.SDK_INT) {
    val activity = LocalActivity.current ?: return
    DisposableEffect(activity, sdk) {
        activity.allowRecentsPicture(false, sdk)
        onDispose { activity.allowRecentsPicture(true, sdk) }
    }
}

private fun Activity.allowRecentsPicture(
    allowed: Boolean,
    sdk: Int,
) {
    when {
        // The device is checked too, as lint requires: [sdk] alone says nothing about what it can call.
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && sdk >= Build.VERSION_CODES.TIRAMISU -> {
            setRecentsScreenshotEnabled(allowed)
        }

        allowed -> {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }

        else -> {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }
}
