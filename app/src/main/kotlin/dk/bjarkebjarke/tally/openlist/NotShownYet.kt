package dk.bjarkebjarke.tally.openlist

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewFontScale
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.connectivity.BannerState
import kotlinx.coroutines.delay

private const val FETCHING_AFTER_MILLIS = 1_000L

/**
 * No list to draw: offline why a list this phone does not hold stays blank. Otherwise, once [fetching], that its items
 * are being fetched (M2-384.1). The screen draws the bar (SYNC-01), of height [room].
 */
@Composable
internal fun NotShownYet(
    state: OpenListUiState,
    banner: BannerState,
    room: Dp,
    modifier: Modifier = Modifier,
    fetching: Boolean = false,
) {
    // Firestore says that a list is not on the phone only after a while on a slow connection: both are on their way
    val onItsWay = state == OpenListUiState.Loading || state == OpenListUiState.NotOnPhone
    Column(modifier) {
        if (state == OpenListUiState.NotOnPhone && banner == BannerState.Offline) {
            CentredMessage(R.string.open_list_not_on_phone, room, Modifier.weight(1f))
        } else if (fetching && onItsWay && banner != BannerState.Offline) {
            CentredMessage(R.string.open_list_fetching, room, Modifier.weight(1f))
        }
    }
}

/**
 * The second before the open list says that its items are being fetched, so a list that opens at once says nothing
 * (M2-384.1). The model holds it for as long as the open lasts: a rotation does not take the text away.
 */
internal class FetchingWait {
    var over by mutableStateOf(false)
}

/**
 * Whether that second is over; it runs while the screen is shown. A rotation inside the second starts it anew, so the
 * text then comes at most a second late.
 */
@Composable
internal fun fetchingDue(wait: FetchingWait): Boolean {
    LaunchedEffect(wait) {
        delay(FETCHING_AFTER_MILLIS)
        wait.over = true
    }
    return wait.over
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
private fun NotShownYetFetchingPreview() {
    TallyTheme {
        Surface {
            NotShownYet(OpenListUiState.NotOnPhone, BannerState.None, 0.dp, fetching = true)
        }
    }
}

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun NotShownYetPreview() {
    TallyTheme {
        Surface {
            NotShownYet(OpenListUiState.NotOnPhone, BannerState.Offline, 0.dp)
        }
    }
}
