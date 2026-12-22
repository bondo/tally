package dk.bjarkebjarke.tally.totp

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PersistableBundle
import android.widget.Toast
import androidx.core.net.toUri
import dk.bjarkebjarke.tally.R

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
    if (sdk < 0) return
    val clip = ClipData.newPlainText(context.getString(R.string.totp_key_label), key.filterNot { it.isWhitespace() })
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
    }
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
        Toast.makeText(context, R.string.totp_key_copied, Toast.LENGTH_SHORT).show()
    }
}
