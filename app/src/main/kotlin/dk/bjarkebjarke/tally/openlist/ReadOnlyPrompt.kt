package dk.bjarkebjarke.tally.openlist

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewFontScale
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.Dp
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.Spacing
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.list.ItemFilter
import dk.bjarkebjarke.tally.update.openPlayListing

/** The list's schemaVersion is newer than this app knows (M2-80.3): why nothing can be edited, and the way out. */
@Composable
internal fun ReadOnlyPrompt() {
    val uriHandler = LocalUriHandler.current
    Column(
        Modifier.fillMaxWidth().padding(horizontal = Spacing.l, vertical = Spacing.s),
        verticalArrangement = Arrangement.spacedBy(Spacing.s),
    ) {
        Text(
            stringResource(R.string.open_list_read_only),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyLarge,
        )
        OutlinedButton({ openPlayListing(uriHandler) }) { Text(stringResource(R.string.gate_update_button)) }
    }
}

/** The key of the line that takes the rows' place in a list [promptAndHeader] begins. */
internal const val NONE_KEY = "none"

/** The header's place in such a list: after the prompt. */
private const val HEADER_INDEX = 1

/**
 * When [filter] leaves no rows and the line saying so is not wholly in view, the prompt is scrolled away: a lazy line
 * below the fold is not there for TalkBack to read out (issue #1207, A-09). Under the lowest [covered] of the list,
 * where the Offline bar lies, is not in view either.
 */
@Composable
internal fun BringNoneIntoView(
    list: LazyListState,
    none: Boolean,
    filter: ItemFilter,
    covered: Dp?,
) {
    val under = with(LocalDensity.current) { covered?.roundToPx() ?: 0 }
    LaunchedEffect(none, filter) {
        if (!none) return@LaunchedEffect
        // the list is measured after this effect starts
        withFrameNanos {}
        val info = list.layoutInfo
        val line = info.visibleItemsInfo.find { it.key == NONE_KEY }
        val inView = line != null && line.offset + line.size <= info.viewportEndOffset - under
        if (list.firstVisibleItemIndex > 0 || !inView) list.scrollToItem(HEADER_INDEX)
    }
}

/**
 * A list that turns read-only while open keeps its first row in place, which would leave the new prompt above the
 * screen and not composed (LIST-01.8): go to the top. Not on a return or a rotation, which keep the place.
 */
@Composable
internal fun ShowNewPrompt(
    list: LazyListState,
    prompt: Boolean,
) {
    var had by remember { mutableStateOf(prompt) }
    LaunchedEffect(prompt) {
        if (prompt && !had) list.scrollToItem(0)
        had = prompt
    }
}

/** The update prompt, then [header], which stays at the top when the prompt has scrolled away. */
internal fun LazyListScope.promptAndHeader(header: @Composable () -> Unit) {
    item { ReadOnlyPrompt() }
    stickyHeader { header() }
}

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun ReadOnlyPromptPreview() {
    TallyTheme {
        Surface {
            ReadOnlyPrompt()
        }
    }
}
