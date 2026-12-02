package dk.bjarkebjarke.tally

import android.graphics.Bitmap
import androidx.compose.ui.test.SemanticsNodeInteraction
import com.github.takahirom.roborazzi.captureRoboImage

/**
 * Issue 501: the pixels a golden is compared with, drawn now by [captureFreshFrame]. Roborazzi's own node capture
 * copies the window's last frame (PixelCopy), which HWUI can leave without the content under Robolectric (issues 448,
 * 501).
 */
fun SemanticsNodeInteraction.goldenBitmap(): Bitmap = captureFreshFrame()

/** Issue 501: compares the node with the golden `src/test/screenshots/[fileName]` ([ScreenshotOptions.exact]). */
fun SemanticsNodeInteraction.captureGolden(fileName: String) =
    goldenBitmap().captureRoboImage("src/test/screenshots/$fileName", roborazziOptions = ScreenshotOptions.exact)
