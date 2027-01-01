package dk.bjarkebjarke.tally.connectivity

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewFontScale
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.Spacing
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.connectivity.BannerState
import kotlin.math.max

/**
 * SYNC-01.8 (M2-412.3; wireframes 115 to 118): while online with a change that has waited long, a button for a top bar
 * in place of the bar, and nothing otherwise. A tap shows the text under it until a tap elsewhere, Back or the button
 * going away; no timer does. TalkBack says the button when it appears, once for each wait, which [announcement] keeps;
 * without one, as in a preview, each time.
 */
@Composable
internal fun WaitingSign(
    banner: BannerState,
    announcement: WaitAnnouncement? = null,
) {
    if (banner != BannerState.Waiting) return
    val text = stringResource(R.string.offline_banner_waiting)
    // Not saveable: a text saved as open would open by itself with a later wait
    var shown by remember { mutableStateOf(false) }
    // Kept while the button shows: a live region taken away again might not be read
    val announce = remember { announcement?.due != false }
    SideEffect(announcement) { announcement?.said() }
    Box {
        val live = if (announce) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier
        IconButton({ shown = true }, live) {
            Icon(painterResource(R.drawable.ic_cloud_clock), text)
        }
        if (shown) {
            Popup(UnderEndInWindow, { shown = false }, PopupProperties(focusable = true)) { WaitingText(text) }
        }
    }
}

/** Under the anchor and ending where it ends, but never past a side of the window (a long text at 200 %). */
private object UnderEndInWindow : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val end = max(0, windowSize.width - popupContentSize.width)
        return IntOffset((anchorBounds.right - popupContentSize.width).coerceIn(0, end), anchorBounds.bottom)
    }
}

/** Like a plain tooltip (wireframe 116). */
@Composable
private fun WaitingText(text: String) {
    Surface(
        // clear of the sides of the window, also where the text is as wide as it
        Modifier.padding(horizontal = Spacing.s),
        shape = MaterialTheme.shapes.extraSmall,
        color = MaterialTheme.colorScheme.inverseSurface,
        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
    ) {
        Text(
            text,
            // TalkBack has said it as the button's name
            Modifier
                .padding(horizontal = Spacing.s, vertical = Spacing.xs)
                .semantics { hideFromAccessibility() },
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun WaitingSignPreview() {
    TallyTheme {
        Surface { WaitingSign(BannerState.Waiting) }
    }
}
