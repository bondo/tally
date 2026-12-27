package dk.bjarkebjarke.tally.home

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import dk.bjarkebjarke.tally.R

/** No list at all: the empty state, or, before the server has answered (LIST-01.16), that none are on this phone. */
@Composable
internal fun NoLists(notOnPhone: Boolean) {
    if (notOnPhone) NotOnPhoneLists() else EmptyLists()
}

/** Not the empty state, as there may well be lists: they have not been read yet. */
@Composable
private fun NotOnPhoneLists() {
    CentredMessage {
        Text(
            stringResource(R.string.lists_not_on_phone),
            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
        )
    }
}
