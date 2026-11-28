package dk.bjarkebjarke.tally.launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.ScreenshotOptions
import io.kotest.assertions.withClue
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import kotlin.math.hypot

/**
 * AdaptiveIconDrawable draws it: the visible tile under the default mask), and the rule that the foreground and
 * monochrome artwork stays inside the adaptive-icon safe zone: the circle of 66 of the 108 dp canvas, which every
 * launcher mask keeps.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LauncherIconRenderTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun render(id: Int): Bitmap {
        val drawable: Drawable = checkNotNull(context.getDrawable(id))
        val bitmap = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        drawable.setBounds(0, 0, SIZE, SIZE)
        drawable.draw(Canvas(bitmap))
        return bitmap
    }

    private fun opaquePixels(bitmap: Bitmap): List<Pair<Int, Int>> =
        (0 until SIZE).flatMap { y -> (0 until SIZE).map { x -> x to y } }.filter { (x, y) ->
            (bitmap.getPixel(x, y) ushr ALPHA_SHIFT) != 0
        }

    private fun assertInsideSafeZone(id: Int) {
        val pixels = opaquePixels(render(id))
        pixels.size shouldBeGreaterThan 0
        val centre = SIZE / 2.0
        val radius = SIZE * SAFE_ZONE_DP / CANVAS_DP / 2.0
        pixels.filter { (x, y) -> hypot(x + 0.5 - centre, y + 0.5 - centre) > radius } shouldBe emptyList()
    }

    @Test
    fun theForegroundStaysInsideTheSafeZone() = assertInsideSafeZone(R.drawable.ic_launcher_foreground)

    @Test
    fun theMonochromeLayerStaysInsideTheSafeZone() = assertInsideSafeZone(R.drawable.ic_launcher_monochrome)

    @Test
    fun theBackgroundIsOneOpaqueGround() {
        val bitmap = render(R.drawable.ic_launcher_background)
        val ground = 0xFF006878.toInt()
        opaquePixels(bitmap).size shouldBe SIZE * SIZE
        (0 until SIZE).all { bitmap.getPixel(it, it) == ground } shouldBe true
    }

    @Test
    fun theMonochromeLayerIsOneColour() {
        val bitmap = render(R.drawable.ic_launcher_monochrome)
        opaquePixels(bitmap).map { (x, y) -> bitmap.getPixel(x, y) and RGB_MASK }.toSet().size shouldBe 1
    }

    private fun pixel(
        id: Int,
        x: Double,
        y: Double,
    ): Int = render(id).getPixel(px(x), px(y))

    /** A point of the 04-4 viewBox 100, as it lands on the 432 px canvas (scale 0.72, offset 18 of 108 dp). */
    private fun px(v: Double): Int = ((OFFSET_DP + SCALE * v) * SIZE / CANVAS_DP).toInt()

    /** Every sample is a viewBox 100 point at least 2 px inside its shape (strips are 14 px or wider on the canvas). */
    private fun expectColour(
        id: Int,
        x: Double,
        y: Double,
        colour: Int,
        part: String,
    ) = withClue("$part at ($x, $y) of 100") { pixel(id, x, y) shouldBe colour }

    private fun expectAlpha(
        id: Int,
        x: Double,
        y: Double,
        visible: Boolean,
        part: String,
    ) = withClue("$part at ($x, $y) of 100") { (pixel(id, x, y) ushr ALPHA_SHIFT != 0) shouldBe visible }

    @Test
    fun theForegroundDrawsTheSignedOffShape() {
        val id = R.drawable.ic_launcher_foreground
        expectColour(id, 60.0, 50.0, WHITE, "the card")
        expectColour(id, 58.0, 57.0, GROUND, "the short row on the check's line")
        expectColour(id, 50.0, 69.0, GROUND, "the long second row")
        expectColour(id, 50.0, 20.0, WHITE, "the roof's apex")
        expectAlpha(id, 50.0, 40.0, visible = false, part = "the gap under the roof")
    }

    /** Canvas view 04-9: the roof and the card filled, the check and the rows cut out. */
    @Test
    fun theMonochromeLayerCutsTheCheckAndTheRowsOutOfTheCard() {
        val id = R.drawable.ic_launcher_monochrome
        expectAlpha(id, 60.0, 50.0, visible = true, part = "the card")
        expectAlpha(id, 37.5, 60.5, visible = false, part = "the check's vertex")
        expectAlpha(id, 58.0, 57.0, visible = false, part = "the short row")
        expectAlpha(id, 50.0, 69.0, visible = false, part = "the long row")
        expectAlpha(id, 50.0, 20.0, visible = true, part = "the roof's apex")
    }

    @Test
    fun goldenBackground() = render(R.drawable.ic_launcher_background).golden("LauncherIcon_background.png")

    @Test
    fun goldenForeground() = render(R.drawable.ic_launcher_foreground).golden("LauncherIcon_foreground.png")

    @Test
    fun goldenMonochrome() = render(R.drawable.ic_launcher_monochrome).golden("LauncherIcon_monochrome.png")

    @Test
    fun goldenAdaptiveIcon() = render(R.mipmap.ic_launcher).golden("LauncherIcon_adaptive.png")

    private fun Bitmap.golden(fileName: String) =
        captureRoboImage("src/test/screenshots/$fileName", roborazziOptions = ScreenshotOptions.exact)

    private companion object {
        const val SIZE = 432
        const val SCALE = 0.72
        const val OFFSET_DP = 18.0
        const val GROUND = 0xFF006878.toInt()
        const val WHITE = 0xFFFFFFFF.toInt()
        const val CANVAS_DP = 108.0
        const val SAFE_ZONE_DP = 66.0
        const val ALPHA_SHIFT = 24
        const val RGB_MASK = 0xFFFFFF
    }
}
