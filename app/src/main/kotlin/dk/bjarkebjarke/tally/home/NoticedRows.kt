package dk.bjarkebjarke.tally.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewFontScale
import androidx.compose.ui.tooling.preview.PreviewLightDark
import dk.bjarkebjarke.tally.Sizes
import dk.bjarkebjarke.tally.Spacing
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.list.ListRow
import dk.bjarkebjarke.tally.domain.list.ListTypeFilter
import dk.bjarkebjarke.tally.domain.list.Progress
import dk.bjarkebjarke.tally.domain.list.Sharing

/**
 * The rows, under the partial-read notice when there is one: the first item, so it scrolls away with them. One that
 * comes while the list is scrolled down stays above the screen, and is read when it is scrolled to.
 */
@Composable
internal fun Rows(
    state: ListsUiState.Loaded,
    actions: ListsActions,
    onOpenList: (String) -> Unit,
) {
    val scroll = rememberLazyListState()
    val notice = state.partialNotice
    val showed = remember { mutableStateOf(notice != null) }
    if ((notice != null) != showed.value) {
        showed.value = notice != null
        // a list keeps its first row in place: at the top, the new item would else be above the screen
        val atTop = Snapshot.withoutReadObservation { !scroll.canScrollBackward }
        if (notice != null && atTop) scroll.requestScrollToItem(0)
    }
    LazyColumn(
        Modifier.fillMaxSize(),
        state = scroll,
        contentPadding = PaddingValues(start = Spacing.l, end = Spacing.l, top = Spacing.s, bottom = Sizes.fab * 2),
        verticalArrangement = Arrangement.spacedBy(Spacing.s),
    ) {
        if (notice != null) item(key = NOTICE_KEY) { PartialReadCard(notice, actions.heard, actions.onRetry) }
        items(state.rows, key = { it.id }) { row -> ListRowCard(row) { onOpenList(row.id) } }
    }
}

/** Every list is of the other type (LIST-07.4), under the partial-read notice when there is one: both scroll. */
@Composable
internal fun HiddenLists(
    state: ListsUiState.Loaded,
    actions: ListsActions,
) {
    val showAll = { actions.onShowType(ListTypeFilter.ALL) }
    val notice = state.partialNotice ?: return NoListOfType(state.type, showAll)
    var card by remember { mutableIntStateOf(0) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val screen = constraints.maxHeight
        LazyColumn(Modifier.fillMaxSize()) {
            item(key = NOTICE_KEY) {
                val around = Modifier.padding(horizontal = Spacing.l, vertical = Spacing.s)
                PartialReadCard(
                    notice,
                    actions.heard,
                    actions.onRetry,
                    Modifier.onSizeChanged { card = it.height }.then(around),
                )
            }
            // centred in what is left under the card, so that "Show all" starts clear of the Create list button
            item { NoListOfType(state.type, showAll, height = screen - card) }
        }
    }
}

private const val NOTICE_KEY = "partial read notice"

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun NoticedRowsPreview() {
    val rows = listOf(ListRow("a", "Indk\u00F8b", Progress(2, 11), Sharing.Private))
    TallyTheme {
        val state = ListsUiState.Loaded(rows, partialNotice = PartialNotice(1))
        Rows(state, ListsActions({}, {}, {}, {}, {}), onOpenList = {})
    }
}
