package dk.bjarkebjarke.tally

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.platform.graphics.HardwareRendererCompat
import dk.bjarkebjarke.tally.domain.start.StartStep
import dk.bjarkebjarke.tally.start.StartUiState
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Issue 501: the screenshot goldens must be drawn from a fresh frame, not from the window's last one. Roborazzi
 * compares what [goldenBitmap] returns, and a plain unit test run compares nothing, so these tests read the bitmap.
 * HWUI drawing is off while the content is set, so the window's frame with the content never reaches the window's
 * surface: the state HWUI left in CI when it dropped that frame as already drawn (issue 448; the failed
 * `UpdateScreenScreenshotTest.englishLight` run of issue 501).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = DEVICE)
class GoldenCaptureTest {
    @get:Rule
    val compose = createComposeRule()

    /** Sets [content] while the window's frame cannot be drawn; the window capture must then be one flat colour. */
    private fun setContentWithTheWindowFrameDropped(content: @Composable () -> Unit) {
        val drawing = HardwareRendererCompat.isDrawingEnabled()
        HardwareRendererCompat.setDrawingEnabled(false)
        try {
            compose.setContent(content)
            compose.waitForIdle()
        } finally {
            HardwareRendererCompat.setDrawingEnabled(drawing)
        }
        withClue("precondition: the window's last frame has no content, so the window capture is one flat colour") {
            compose
                .onRoot()
                .captureToImage()
                .asAndroidBitmap()
                .isFlat() shouldBe true
        }
    }

    private fun Bitmap.isFlat(): Boolean {
        val pixels = IntArray(width * height).also { getPixels(it, 0, width, 0, 0, width, height) }
        return pixels.all { it == pixels.first() }
    }

    @Test
    fun theGoldenShowsTheContentWhenTheWindowFrameWithItWasDropped() {
        setContentWithTheWindowFrameDropped { Box(Modifier.fillMaxSize().background(Color(FILL))) }
        val golden = compose.onRoot().goldenBitmap()
        withClue("the golden is the fill colour at the corners and the middle") {
            listOf(0 to 0, golden.width / 2 to golden.height / 2, golden.width - 1 to golden.height - 1)
                .map { (x, y) -> golden.getPixel(x, y) } shouldBe List(3) { FILL.toInt() }
        }
    }

    @Test
    fun theGoldenOfARealScreenIsNotFlatWhenTheWindowFrameWithItWasDropped() {
        setContentWithTheWindowFrameDropped { TallyAppNoOps(StartUiState.Ready(StartStep.Update), darkTheme = false) }
        compose.onRoot().goldenBitmap().isFlat() shouldBe false
    }

    @Test
    fun theGoldenFollowsARecomposition() {
        var fill by mutableStateOf(Color(FILL))
        compose.setContent { Box(Modifier.fillMaxSize().background(fill)) }
        compose.waitForIdle()
        compose.onRoot().goldenBitmap().getPixel(0, 0) shouldBe FILL.toInt()
        fill = Color(OTHER_FILL)
        compose.waitForIdle()
        compose.onRoot().goldenBitmap().getPixel(0, 0) shouldBe Color(OTHER_FILL).toArgb()
    }
}

private const val DEVICE = "en-w360dp-h640dp-xhdpi"
private const val FILL = 0xFF123456L
private const val OTHER_FILL = 0xFF654321L
