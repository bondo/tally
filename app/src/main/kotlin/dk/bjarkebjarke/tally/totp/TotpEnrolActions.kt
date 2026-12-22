package dk.bjarkebjarke.tally.totp

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PersistableBundle
import android.widget.Toast
import androidx.core.net.toUri
import dk.bjarkebjarke.tally.R

/** `ClipDescription.EXTRA_IS_SENSITIVE`, written out because the constant is newer than the app's minSdk. */
private const val IS_SENSITIVE = "android.content.extra.IS_SENSITIVE"

/**
 * Hands the `otpauth://` [uri] to an authenticator app (M2-168); false when no app answers. Any app of the user's may
 * answer it, so this is called only on the user's tap. The URI holds the key: it is never logged.
 */
internal fun openAuthenticatorApp(
    context: Context,
    uri: String,
): Boolean =
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, uri.toUri()))
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false // an app that answers the link but wants a permission Tally lacks
    }

/**
 * Puts [key], without its display spaces, on the clipboard, marked sensitive so that the system preview hides it
 * (M2-168). Before Android 13 nothing on screen says that it was copied, so a toast does.
 */
internal fun copyTotpKey(
    context: Context,
    key: String,
    sdk: Int = Build.VERSION.SDK_INT,
) {
    val clip = ClipData.newPlainText(context.getString(R.string.totp_key_label), key.filterNot { it.isWhitespace() })
    // Set on every version: the platform and keyboards older than the constant read the same key.
    clip.description.extras = PersistableBundle().apply { putBoolean(IS_SENSITIVE, true) }
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
    if (sdk < Build.VERSION_CODES.TIRAMISU) {
        Toast.makeText(context, R.string.totp_key_copied, Toast.LENGTH_SHORT).show()
    }
}
