package dk.bjarkebjarke.tally.openlist

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewFontScale
import androidx.compose.ui.tooling.preview.PreviewLightDark
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.TallyTheme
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

/**
 * The top bar's name: the list's once it is read, [listName] while it is on its way (M2-384), and none for one that is
 * left, as [listName] can be from before a rename.
 */
internal fun titleOf(
    state: OpenListUiState,
    listName: String?,
): String =
    when (state) {
        is OpenListUiState.Loaded -> state.name
        OpenListUiState.Loading, OpenListUiState.NotOnPhone -> listName.orEmpty()
        OpenListUiState.Gone, OpenListUiState.Archived -> ""
    }

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun NotShownYetPreview() {
    TallyTheme {
        Surface {
            NotShownYet(OpenListUiState.NotOnPhone, BannerState.Offline)
        }
    }
}
