package dk.bjarkebjarke.tally.connectivity

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewFontScale
import androidx.compose.ui.tooling.preview.PreviewLightDark
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.Spacing
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.connectivity.BannerState

const val OFFLINE_BANNER_TAG = "offline_banner"

/**
 * SYNC-01 (OQ-14; wireframe 06): the bar that says the phone is offline and that changes are sent when it is online
 * again, or, while online with a change that has waited long (M2-411), that changes are waiting. The text only, no
 * count of waiting changes (M2 plan L14). A live region, so TalkBack says it when it appears.
 */
@Composable
fun OfflineBanner(
    state: BannerState,
    modifier: Modifier = Modifier,
) {
    OfflineBar(stringResource(state.text()), modifier)
}

/** The bar itself: the log of changes says with it that changes may be missing (LIST-08.9). */
@Composable
internal fun OfflineBar(
    text: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier.fillMaxWidth().testTag(OFFLINE_BANNER_TAG).semantics { liveRegion = LiveRegionMode.Polite },
        color = MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
    ) {
        Row(
            Modifier.padding(horizontal = Spacing.l, vertical = Spacing.s),
            horizontalArrangement = Arrangement.spacedBy(Spacing.m),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painterResource(R.drawable.ic_cloud_off), null)
            Text(text, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

private fun BannerState.text(): Int =
    when (this) {
        BannerState.Waiting -> R.string.offline_banner_waiting
        else -> R.string.offline_banner
    }

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun OfflineBannerPreview() {
    TallyTheme {
        OfflineBanner(BannerState.Offline)
    }
}
