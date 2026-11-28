package dk.bjarkebjarke.tally.signin

import androidx.compose.foundation.layout.size
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import dk.bjarkebjarke.tally.TallyTheme
import io.kotest.matchers.collections.shouldContain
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

    private fun pixelsOf(dark: Boolean): Pair<Set<Int>, ColorScheme> {
        lateinit var scheme: ColorScheme
        compose.setContent {
            TallyTheme(dark) {
                scheme = MaterialTheme.colorScheme
                Frame { OverhangMark(Modifier.size(MARK_DP.dp).testTag(TAG)) }
            }
        }
        val bitmap = compose.onNodeWithTag(TAG).captureToImage().asAndroidBitmap()
        val colours = HashSet<Int>()
        for (y in 0 until bitmap.height) for (x in 0 until bitmap.width) colours += bitmap.getPixel(x, y)
        return colours to scheme
    }

    @Composable
    private fun Frame(content: @Composable () -> Unit) =
        Surface(color = MaterialTheme.colorScheme.surface, content = content)

    private fun check(dark: Boolean) {
        val (colours, scheme) = pixelsOf(dark)
        colours shouldContain scheme.primary.toArgb()
        colours shouldContain scheme.primaryContainer.toArgb()
        colours shouldContain scheme.tertiary.toArgb()
    }

    @Test
    fun usesThemeRolesInLight() = check(dark = false)

    @Test
    fun usesThemeRolesInDark() = check(dark = true)

    private companion object {
        const val TAG = "overhang_mark"
        const val MARK_DP = 72
    }
}
