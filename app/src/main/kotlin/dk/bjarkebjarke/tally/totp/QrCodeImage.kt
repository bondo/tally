package dk.bjarkebjarke.tally.totp

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import dk.bjarkebjarke.tally.QrColors
import dk.bjarkebjarke.tally.Sizes

/** Squares of quiet zone on each side, as the QR standard asks, so a camera finds the code on a dark screen too. */
private const val QUIET_ZONE = 4

/**
 * The QR code of [text], black on white in both themes (a scanner needs the contrast), [Sizes.qrCode] wide with its
 * quiet zone. [description] is what TalkBack says; the key beside it is the way to the same setup without a camera.
 */
@Composable
fun QrCodeImage(
    text: String,
    description: String,
    modifier: Modifier = Modifier,
) {
    val matrix = remember(text) { QrMatrix.of(text) }
    Canvas(
        modifier
            .size(Sizes.qrCode)
            .background(QrColors.light, MaterialTheme.shapes.small)
            .semantics { contentDescription = description },
    ) {
        val square = size.width / (matrix.size + 2 * QUIET_ZONE)
        for (y in 0 until matrix.size) {
            for (x in 0 until matrix.size) {
                if (matrix[x, y]) {
                    drawRect(
                        QrColors.dark,
                        Offset((x + QUIET_ZONE) * square, (y + QUIET_ZONE) * square),
                        Size(square, square),
                    )
                }
            }
        }
    }
}
