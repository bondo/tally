package dk.bjarkebjarke.tally

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.captureToImage
import com.github.takahirom.roborazzi.captureRoboImage

/** Issue 501: the pixels a golden is compared with. */
fun SemanticsNodeInteraction.goldenBitmap(): Bitmap = captureToImage().asAndroidBitmap()

/** Issue 501: compares the node with the golden `src/test/screenshots/[fileName]` ([ScreenshotOptions.exact]). */
fun SemanticsNodeInteraction.captureGolden(fileName: String) =
    goldenBitmap().captureRoboImage("src/test/screenshots/$fileName", roborazziOptions = ScreenshotOptions.exact)
