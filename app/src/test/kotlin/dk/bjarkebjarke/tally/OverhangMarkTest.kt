package dk.bjarkebjarke.tally

import android.graphics.Bitmap
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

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

    /** Renders the mark 300 dp wide (the test window is 320 dp wide), so every strip is wide enough to sample. */
    private fun render(dark: Boolean): Pair<Bitmap, ColorScheme> {
        lateinit var scheme: ColorScheme
        compose.setContent {
            TallyTheme(dark) {
                scheme = MaterialTheme.colorScheme
                Frame { OverhangMark(Modifier.size(MARK_DP.dp).testTag(TAG)) }
            }
        }
        return compose.onNodeWithTag(TAG).captureToImage().asAndroidBitmap() to scheme
    }

    @Composable
    private fun Frame(content: @Composable () -> Unit) =
        Surface(color = MaterialTheme.colorScheme.surface, content = content)

    /** A viewBox 100 point, as a pixel; every sample is at least 2 px inside its shape (strips are 15 dp or more). */
    private fun Bitmap.at(
        x: Double,
        y: Double,
    ): Int = getPixel((x * width / VIEW_BOX).toInt(), (y * height / VIEW_BOX).toInt())

    private fun check(
        dark: Boolean,
        roofRole: (ColorScheme) -> Color = { it.primary },
    ) {
        val (bitmap, scheme) = render(dark)

        fun expect(
            x: Double,
            y: Double,
            colour: Color,
            part: String,
        ) = withClue("$part at ($x, $y) of 100") { bitmap.at(x, y) shouldBe colour.toArgb() }
        expect(34.5, 32.5, roofRole(scheme), "the roof's middle") // on the centre line of the left slope
        expect(60.0, 50.0, scheme.primaryContainer, "the card")
        expect(35.25, 58.25, scheme.tertiary, "the check's short stroke") // the middle of A to B
        expect(58.0, 57.0, scheme.primary, "the short row")
        expect(50.0, 69.0, scheme.primary, "the long row")
    }

    @Test
    fun usesThemeRolesInLight() = check(dark = false)

    @Test
    fun usesThemeRolesInDark() = check(dark = true)

    /** The check must still fail on a wrong colour role, and its message must carry the sampled ARGB (issue 448). */
    @Test
    fun failsOnAWrongColourRoleAndNamesTheSampledArgb() {
        val error = shouldThrow<AssertionError> { check(dark = false, roofRole = { it.tertiary }) }
        error.message.orEmpty() shouldContain "sampled ARGB 0x"
    }

    private companion object {
        const val TAG = "overhang_mark"
        const val MARK_DP = 300
        const val VIEW_BOX = 100.0
    }
}
