package dk.bjarkebjarke.tally

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.platform.graphics.HardwareRendererCompat
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.util.Locale
import kotlin.math.roundToInt

/**
 * M1-131 (owner decision 7243432828 item 1): the in-app mark is the icon 04-4 "Overhang" shape drawn in theme roles on
 * the theme surface, not on the teal ground: the roof and the card's rows in primary, the card in primaryContainer, the
 * check in tertiary. Checked in both themes, so a literal colour would fail one of them.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OverhangMarkTest {
    @get:Rule
    val compose = createComposeRule()

    /**
     * Renders the mark 300 dp wide (the test window is 320 dp wide), so every strip is wide enough to sample. With
     * [windowFrameDropped], HWUI drawing is off while the mark's window frame is drawn, so that frame never reaches the
     * window's surface: the state HWUI left in CI when it dropped that frame as already drawn (issue 448). The sample
     * comes from [captureFreshFrame], not from the window's last frame (`captureToImage`).
     */
    private fun render(
        dark: Boolean,
        windowFrameDropped: Boolean = false,
    ): Pair<Bitmap, ColorScheme> {
        lateinit var scheme: ColorScheme
        val drawing = HardwareRendererCompat.isDrawingEnabled()
        if (windowFrameDropped) HardwareRendererCompat.setDrawingEnabled(false)
        try {
            compose.setContent {
                TallyTheme(dark) {
                    scheme = MaterialTheme.colorScheme
                    Frame { OverhangMark(Modifier.size(MARK_DP.dp).testTag(TAG)) }
                }
            }
            compose.waitForIdle()
            if (windowFrameDropped) {
                withClue(
                    "precondition: the window's last frame has no mark, so the window capture is one flat colour",
                ) {
                    compose
                        .onNodeWithTag(TAG)
                        .captureToImage()
                        .asAndroidBitmap()
                        .isFlat() shouldBe true
                }
            }
            return compose.onNodeWithTag(TAG).captureFreshFrame() to scheme
        } finally {
            HardwareRendererCompat.setDrawingEnabled(drawing)
        }
    }

    private fun Bitmap.isFlat(): Boolean {
        val pixels = IntArray(width * height).also { getPixels(it, 0, width, 0, 0, width, height) }
        return pixels.all { it == pixels.first() }
    }

    @Composable
    private fun Frame(content: @Composable () -> Unit) =
        Surface(color = MaterialTheme.colorScheme.surface, content = content)

    /** The 3x3 pixels around a viewBox 100 point (samples are 7.5 px+ inside: hardening only). */
    private fun Bitmap.patchAt(
        x: Double,
        y: Double,
    ): List<Int> {
        val cx = (x * width / VIEW_BOX).toInt()
        val cy = (y * height / VIEW_BOX).toInt()
        return (-1..1).flatMap { dy -> (-1..1).map { dx -> getPixel(cx + dx, cy + dy) } }
    }

    private fun argb(value: Int) = "0x%08X".format(Locale.ROOT, value)

    private fun check(
        dark: Boolean,
        roofRole: (ColorScheme) -> Color = { it.primary },
        windowFrameDropped: Boolean = false,
    ) {
        val (bitmap, scheme) = render(dark, windowFrameDropped)

        /** 5 of the 9 pixels must be the role's colour: robust to an edge pixel, not to a wrong role. */
        fun expect(
            x: Double,
            y: Double,
            colour: Color,
            part: String,
        ) {
            val patch = bitmap.patchAt(x, y)
            val hits = patch.count { it == colour.toArgb() }
            withClue(
                "$part at ($x, $y) of 100: expected ARGB ${argb(
                    colour.toArgb(),
                )}, sampled ARGB ${patch.joinToString { argb(it) }}",
            ) {
                (hits >= MAJORITY) shouldBe true
            }
        }
        expect(ROOF_X, ROOF_Y, roofRole(scheme), "the roof's middle") // on the centre line of the left slope
        expect(60.0, 50.0, scheme.primaryContainer, "the card")
        expect(35.25, 58.25, scheme.tertiary, "the check's short stroke") // the middle of A to B
        expect(58.0, 57.0, scheme.primary, "the short row")
        expect(50.0, 69.0, scheme.primary, "the long row")
    }

    @Test
    fun usesThemeRolesInLight() = check(dark = false)

    @Test
    fun usesThemeRolesInDark() = check(dark = true)

    /**
     * Issue 448, made certain: in CI HWUI sometimes dropped the window frame that first drew the mark, and the capture
     * came back with only the window background (all nine samples 0xFFFAFAFA). The mark must still be checked as drawn.
     */
    @Test
    fun usesThemeRolesWhenTheWindowFrameWithTheMarkWasDropped() = check(dark = false, windowFrameDropped = true)

    /**
     * The check must still fail on a wrong colour role, and its message must carry the sampled ARGB (issue 448). The
     * message must name primary, the roof's real role, among the samples: this fails because another role was drawn,
     * not because none was.
     */
    @Test
    fun failsOnAWrongColourRoleAndNamesTheSampledArgb() {
        val error = shouldThrow<AssertionError> { check(dark = false, roofRole = { it.tertiary }) }
        error.message.orEmpty() shouldContain "sampled ARGB ${argb(colorSchemeFor(darkTheme = false).primary.toArgb())}"
    }

    /**
     * [captureFreshFrame] draws with a throwaway renderer: a second capture after a recomposition, and the window's own
     * frame after it, must still show the mark in its new colours (issue 448).
     */
    @Test
    fun aFreshFrameFollowsARecompositionAndLeavesTheWindowDrawing() {
        var dark by mutableStateOf(false)
        compose.setContent { TallyTheme(dark) { Frame { OverhangMark(Modifier.size(MARK_DP.dp).testTag(TAG)) } } }
        compose.waitForIdle()
        val node = compose.onNodeWithTag(TAG)
        val light = node.captureFreshFrame().patchAt(ROOF_X, ROOF_Y)
        dark = true
        compose.waitForIdle()
        val primary = { scheme: ColorScheme -> scheme.primary.toArgb() }
        light.toSet() shouldBe setOf(primary(colorSchemeFor(darkTheme = false)))
        node.captureFreshFrame().patchAt(ROOF_X, ROOF_Y).toSet() shouldBe
            setOf(primary(colorSchemeFor(darkTheme = true)))
        node
            .captureToImage()
            .asAndroidBitmap()
            .patchAt(ROOF_X, ROOF_Y)
            .toSet() shouldBe
            setOf(primary(colorSchemeFor(darkTheme = true)))
    }

    /**
     * R1-01 on PR 500: [captureFreshFrame] crops at the node's rounded edges, clamped to the frame. The node is moved
     * 10.5 px right; its bounds in window are clipped to the window, 10.5 to 320 px (measured). The old crop rounded
     * left and width apart: 310 px (309.5 rounded) from x = 11, past the 320 px frame.
     */
    @Test
    fun aFreshFrameOfAFractionalNodeAtTheWindowEdgeIsCroppedToIt() {
        lateinit var scheme: ColorScheme
        compose.setContent {
            TallyTheme(darkTheme = false) {
                scheme = MaterialTheme.colorScheme
                Box(
                    Modifier
                        .fillMaxWidth()
                        .graphicsLayer { translationX = FRACTIONAL_PX }
                        .height(MARK_DP.dp)
                        .background(scheme.primary)
                        .testTag(TAG),
                )
            }
        }
        compose.waitForIdle()
        val window = compose.onRoot().fetchSemanticsNode().boundsInWindow
        val capture = compose.onNodeWithTag(TAG).captureFreshFrame()
        capture.width shouldBe window.right.roundToInt() - FRACTIONAL_PX.roundToInt()
        capture.patchAt(VIEW_BOX / 2, VIEW_BOX / 2).toSet() shouldBe setOf(scheme.primary.toArgb())
    }

    private companion object {
        const val TAG = "overhang_mark"
        const val MARK_DP = 300
        const val VIEW_BOX = 100.0
        const val MAJORITY = 5
        const val FRACTIONAL_PX = 10.5f
        const val ROOF_X = 34.5
        const val ROOF_Y = 32.5
    }
}
