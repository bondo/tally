package dk.bjarkebjarke.tally

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewFontScale
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import dk.bjarkebjarke.tally.update.UpdateScreen

/**
 * The widest content gets (M2-163.1, owner choice on #1088: a centred column). It is the upper bound of the compact
 * window size class, so a compact window uses all of its width and a wider one keeps the width the screens were drawn
 * for. Material's own dialogs (560 dp) and bottom sheets (640 dp) are capped at about the same width.
 */
private val ContentMaxWidth = 600.dp

/** At most [ContentMaxWidth] wide. For content in a window of its own, such as a sheet; screens get [AppSurface]. */
fun Modifier.contentWidth(): Modifier = widthIn(max = ContentMaxWidth).fillMaxWidth()

/** The side insets. Padded outside the column, which is then centred between them and whose content pads no more. */
@Composable
fun sideInsets(): WindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)

/**
 * The app's background, and the one place the screens' width is decided: [content] in a column centred in the window.
 * The side insets (a navigation bar or a cutout of a sideways phone) are taken here, so a screen's Scaffold does not
 * pad for them again. The layout is the same at every size, so a size change keeps what the screens remember.
 */
@Composable
fun AppSurface(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    // M2-42: uiautomator sees test tags as resource ids, so the startup script (M2-43) drives the real screens.
    Surface(modifier.fillMaxSize().semantics { testTagsAsResourceId = true }) {
        Box(
            Modifier.windowInsetsPadding(sideInsets()),
            contentAlignment = Alignment.TopCenter,
        ) {
            Box(Modifier.contentWidth().fillMaxHeight(), propagateMinConstraints = true) { content() }
        }
    }
}

@Preview(locale = "da", widthDp = 840)
@PreviewLightDark
@PreviewFontScale
@Composable
private fun AppSurfacePreview() {
    TallyTheme { AppSurface { UpdateScreen() } }
}
