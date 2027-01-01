package dk.bjarkebjarke.tally.connectivity

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewFontScale
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.Sizes
import dk.bjarkebjarke.tally.Spacing
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.connectivity.BannerState
import kotlin.math.roundToInt

/**
 * SYNC-01.8 (M2-412.3; wireframes 115 to 118): while online with a change that has waited long, a button for a top bar
 * in place of the bar, and nothing otherwise. A tap shows the text under it until a tap elsewhere, Back or the button
 * going away; no timer does.
 */
@Composable
internal fun WaitingSign(banner: BannerState) {
    if (banner != BannerState.Waiting) return
    val text = stringResource(R.string.offline_banner_waiting)
    var shown by rememberSaveable { mutableStateOf(false) }
    Box {
        IconButton({ shown = true }) {
            Icon(painterResource(R.drawable.ic_cloud_clock), text)
        }
        if (shown) {
            val below = with(LocalDensity.current) { (Sizes.icon * 2).toPx().roundToInt() }
            Popup(
                Alignment.TopEnd,
                IntOffset(0, below),
                onDismissRequest = { shown = false },
                properties = PopupProperties(focusable = true),
            ) {
                WaitingText(text)
            }
        }
    }
}

/** Like a plain tooltip (wireframe 116). */
@Composable
private fun WaitingText(text: String) {
    Surface(
        shape = MaterialTheme.shapes.extraSmall,
        color = MaterialTheme.colorScheme.inverseSurface,
        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
    ) {
        Text(
            text,
            Modifier.padding(horizontal = Spacing.s, vertical = Spacing.xs),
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
