package dk.bjarkebjarke.tally.totp

import com.google.zxing.BinaryBitmap
import com.google.zxing.LuminanceSource
import com.google.zxing.common.BitMatrix
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.google.zxing.qrcode.encoder.Encoder
import io.kotest.matchers.shouldBe
import org.junit.Test

// trace: M2-49.5.1 AUTH-09.2

/** M2-49.5.1 (AUTH-09.2, wireframe 30): the QR code of the otpauth URI decodes back to exactly that URI. */
class QrMatrixTest {
    /** The matrix drawn [SCALE] pixels per square with a quiet zone, as a camera would see it. */
    private fun decode(matrix: QrMatrix): String {
        val side = (matrix.size + 2 * QUIET) * SCALE
        val bits = BitMatrix(side, side)
        for (y in 0 until matrix.size * SCALE) {
            for (x in 0 until matrix.size * SCALE) {
                if (matrix[x / SCALE, y / SCALE]) bits.set(x + QUIET * SCALE, y + QUIET * SCALE)
            }
        }
        val image = BinaryBitmap(HybridBinarizer(BitMatrixSource(bits)))
        return QRCodeReader().decode(image).text
    }

    @Test
    fun theUriOfTheWireframeRoundTrips() {
        val uri =
            "otpauth://totp/Tally:anna%40example.com?secret=JBSWY3DPEHPK3PXP" +
                "&issuer=Tally&algorithm=SHA1&digits=6&period=30"
        decode(QrMatrix.of(uri)) shouldBe uri
    }

    @Test
    fun aLongUriStillRoundTrips() {
        val email = "a".repeat(60) + "%40" + "b".repeat(60) + ".example.com"
        val uri = "otpauth://totp/Tally:$email?secret=${"A".repeat(32)}&issuer=Tally&algorithm=SHA1&digits=6&period=30"
        decode(QrMatrix.of(uri)) shouldBe uri
    }

    /** ZXing's reader also decodes a mirrored code, so the round trip alone would not notice swapped x and y. */
    @Test
    fun everySquareIsWhereZxingsOwnEncoderPutsIt() {
        val uri = "otpauth://totp/Tally:ann%40example.com?secret=JBSWY3DPEHPK3PXP&issuer=Tally"
        val expected = Encoder.encode(uri, ErrorCorrectionLevel.M).matrix
        val matrix = QrMatrix.of(uri)
        matrix.size shouldBe expected.width
        for (y in 0 until matrix.size) {
            for (x in 0 until matrix.size) {
                matrix[x, y] shouldBe (expected.get(x, y).toInt() == 1)
            }
        }
    }

    @Test
    fun theMatrixIsSquareAndNotEmpty() {
        val matrix = QrMatrix.of("otpauth://totp/Tally:a%40b.dk?secret=JBSWY3DPEHPK3PXP")
        (matrix.size >= 21) shouldBe true
        (0 until matrix.size).any { x -> matrix[x, 0] } shouldBe true
    }

    @Test
    fun outsideTheMatrixIsLight() {
        val matrix = QrMatrix.of("otpauth://totp/x")
        matrix[-1, 0] shouldBe false
        matrix[0, matrix.size] shouldBe false
    }

    private companion object {
        const val QUIET = 4
        const val SCALE = 6
    }
}

/** A bit matrix as an image: set bits are black, the rest white. */
private class BitMatrixSource(
    private val bits: BitMatrix,
) : LuminanceSource(bits.width, bits.height) {
    override fun getRow(
        y: Int,
        row: ByteArray?,
    ): ByteArray = ByteArray(width) { x -> if (bits[x, y]) 0 else -1 }

    override fun getMatrix(): ByteArray = ByteArray(width * height) { i -> if (bits[i % width, i / width]) 0 else -1 }

    override fun isCropSupported(): Boolean = false
}
