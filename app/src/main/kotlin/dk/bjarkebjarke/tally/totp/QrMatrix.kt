package dk.bjarkebjarke.tally.totp

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/** The dark and light squares of a QR code, without the quiet zone around it. */
class QrMatrix private constructor(
    val size: Int,
    private val dark: BooleanArray,
) {
    /** Whether the square at [x], [y] is dark; anything outside the code is light. */
    operator fun get(
        x: Int,
        y: Int,
    ): Boolean = x in 0 until size && y in 0 until size && dark[y * size + x]

    companion object {
        /** The code of [text] (medium error correction); the screen draws the quiet zone. */
        fun of(text: String): QrMatrix {
            val hints = mapOf(EncodeHintType.MARGIN to 0, EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M)
            // A requested size of 0 gives the smallest matrix, one bit per square.
            val bits = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, hints)
            return QrMatrix(
                bits.width,
                BooleanArray(bits.width * bits.height) { bits[it % bits.width, it / bits.width] },
            )
        }
    }
}
