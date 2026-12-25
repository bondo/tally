package dk.bjarkebjarke.tally.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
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

/** [Told] for this screen, kept across a rotation and a visit to a list. */
@Composable
internal fun rememberTold(): Told {
    var told by rememberSaveable { mutableIntStateOf(0) }
    return Told(told) { told = it }
}

/** The rows, under the partial-read notice when there is one: the first item, so it scrolls away with them. */
@Composable
internal fun Rows(
    state: ListsUiState.Loaded,
    told: Told,
    onRetry: () -> Unit,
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
        if (notice != null) item(key = NOTICE_KEY) { PartialReadCard(notice, told, onRetry) }
        items(state.rows, key = { it.id }) { row -> ListRowCard(row) { onOpenList(row.id) } }
    }
}

/** Every list is of the other type (LIST-07.4), with the partial-read notice above that message. */
@Composable
internal fun HiddenLists(
    state: ListsUiState.Loaded,
    told: Told,
    actions: ListsActions,
) {
    Column {
        state.partialNotice?.let {
            PartialReadCard(it, told, actions.onRetry, Modifier.padding(horizontal = Spacing.l, vertical = Spacing.s))
        }
        NoListOfType(state.type) { actions.onShowType(ListTypeFilter.ALL) }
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
        Rows(ListsUiState.Loaded(rows, partialNotice = PartialNotice(1)), Told(0) {}, onRetry = {}, onOpenList = {})
    }
}
