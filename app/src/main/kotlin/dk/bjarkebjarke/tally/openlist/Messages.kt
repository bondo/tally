package dk.bjarkebjarke.tally.openlist

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewFontScale
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.Spacing
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.connectivity.centredClearOfBar

/**
 * One line in the middle of the space under the summary. It takes the place of the rows (or of the list not shown yet),
 * so TalkBack is told.
 */
@Composable
internal fun Message(
    text: Int,
    modifier: Modifier = Modifier,
) {
    Box(modifier.fillMaxWidth().padding(Spacing.xl), contentAlignment = Alignment.Center) { MessageText(text) }
}

/** [Message] in a space of its own: it stands where it is without a bar, and scrolls clear of one of height [room]. */
@Composable
internal fun CentredMessage(
    text: Int,
    room: Dp,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .centredClearOfBar(room, under = Spacing.xl)
            .padding(Spacing.xl),
        contentAlignment = Alignment.Center,
    ) { MessageText(text) }
}

@Composable
private fun MessageText(text: Int) {
    Text(
        stringResource(text),
        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodyLarge,
        textAlign = TextAlign.Center,
    )
}

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun CentredMessagePreview() {
    TallyTheme {
        Surface {
            CentredMessage(R.string.open_list_have_all, 0.dp)
        }
    }
}
