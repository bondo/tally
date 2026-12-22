package dk.bjarkebjarke.tally.openlist

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.connectivity.OfflineBanner
import dk.bjarkebjarke.tally.domain.connectivity.BannerState

/** No list to draw: the offline bar (SYNC-01), and offline why a list this phone does not hold stays blank. */
@Composable
internal fun NotShownYet(
    state: OpenListUiState,
    banner: BannerState,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        if (banner != BannerState.None) OfflineBanner(banner)
        if (state == OpenListUiState.NotOnPhone && banner == BannerState.Offline) {
            Message(R.string.open_list_not_on_phone, Modifier.weight(1f))
        }
    }
}
