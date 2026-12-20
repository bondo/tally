package dk.bjarkebjarke.tally.totp

import android.graphics.Bitmap
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import dk.bjarkebjarke.tally.TallyTheme
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

// trace: M2-49.5.1 AUTH-09.2

/** M2-49.5.1 (AUTH-09.2, wireframe 30): the QR code is drawn black on white, with a quiet zone, in both themes. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class QrCodeImageTest {
    @get:Rule
    val compose = createComposeRule()

    private val uri = "otpauth://totp/Tally:ann%40example.com?secret=JBSWY3DPEHPK3PXP&issuer=Tally"
    private val matrix = QrMatrix.of(uri)

    private fun show(dark: Boolean) =
        compose.setContent {
            TallyTheme(dark) { QrCodeImage(uri, "QR code for an authenticator", Modifier.testTag("qr")) }
        }

    private fun pixels(): Bitmap = compose.onNodeWithTag("qr").captureToImage().asAndroidBitmap()

    /** A square is dark when its centre pixel is, the corners' antialiasing aside. */
    private fun assertDrawsTheMatrix(image: Bitmap) {
        val squares = matrix.size + 2 * QUIET
        val square = image.width.toFloat() / squares

        fun colourAt(
            x: Int,
            y: Int,
        ) = image.getPixel(((x + 0.5f) * square).toInt(), ((y + 0.5f) * square).toInt())
        for (y in 0 until squares) {
            for (x in 0 until squares) {
                val inside = x in QUIET until squares - QUIET && y in QUIET until squares - QUIET
                val dark = inside && matrix[x - QUIET, y - QUIET]
                (android.graphics.Color.red(colourAt(x, y)) < HALF) shouldBe dark
            }
        }
    }

    @Test
    fun everySquareIsBlackOrWhiteAsTheMatrixSaysInTheLightTheme() {
        show(false)
        assertDrawsTheMatrix(pixels())
    }

    @Test
    fun theDarkThemeKeepsTheWhiteBackgroundAndQuietZone() {
        show(true)
        assertDrawsTheMatrix(pixels())
    }

    @Test
    fun talkBackGetsTheDescription() {
        show(false)
        compose.onNodeWithContentDescription("QR code for an authenticator").assertExists()
    }

    private companion object {
        const val QUIET = 4
        const val HALF = 128
    }
}
