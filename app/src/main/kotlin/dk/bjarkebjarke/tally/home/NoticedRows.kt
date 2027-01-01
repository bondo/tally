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
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewFontScale
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.Dp
import dk.bjarkebjarke.tally.Sizes
import dk.bjarkebjarke.tally.Spacing
import dk.bjarkebjarke.tally.StayAtTop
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
    onOpenArchive: () -> Unit,
    room: Dp,
) {
    val scroll = rememberLazyListState()
    val notice = state.partialNotice
    StayAtTop(scroll, if (notice != null) NOTICE_KEY else state.rows.firstOrNull()?.id)
    LazyColumn(
        Modifier.fillMaxSize(),
        state = scroll,
        contentPadding =
            PaddingValues(
                start = Spacing.l,
                end = Spacing.l,
                top = Spacing.s,
                bottom =
                    Sizes.fab * 2 + room,
            ),
        verticalArrangement = Arrangement.spacedBy(Spacing.s),
    ) {
        if (notice != null) item(key = NOTICE_KEY) { PartialReadCard(notice, actions.heard, actions.onRetry) }
        items(state.rows, key = { it.id }) { row -> ListRowCard(row) { onOpenList(row.id) } }
        if (state.archived.isNotEmpty()) item(key = ARCHIVED_KEY) { ArchivedRow(state.archived.size, onOpenArchive) }
    }
}

/**
 * No list row to show: every list not archived, or with none of those every archived one, is of the other type
 * (LIST-07.4), or they could not be read (LIST-01.13).
 * Under the partial-read notice when there is one, and over the Archived row when there are archived lists
 * (LIST-06.2): all scroll.
 */
@Composable
internal fun HiddenLists(
    state: ListsUiState.Loaded,
    actions: ListsActions,
    onOpenArchive: () -> Unit,
    room: Dp,
) {
    val showAll = { actions.onShowType(ListTypeFilter.ALL) }
    val notice = state.partialNotice
    val archived = state.archived.size
    // a failed read comes here only for the Archived row, and has no notice
    if (notice == null && archived == 0) return NoListOfType(state.type, showAll, under = room)
    var card by remember { mutableIntStateOf(0) }
    var row by remember { mutableIntStateOf(0) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val screen = constraints.maxHeight
        // room under the Archived row, so that it starts clear of the Create list button and can scroll above it
        val below = with(LocalDensity.current) { (Sizes.fab * 2).roundToPx() }
        // the card's height is remembered after its notice has gone
        val taken = (if (notice == null) 0 else card) + if (archived == 0) 0 else row + below
        // the Offline bar's room is not [taken]: the message stands where it would with no bar
        val padding = PaddingValues(bottom = if (archived == 0) room else Sizes.fab * 2 + room)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
            if (notice != null) {
                item(key = NOTICE_KEY) {
                    val around = Modifier.padding(horizontal = Spacing.l, vertical = Spacing.s)
                    PartialReadCard(
                        notice,
                        actions.heard,
                        actions.onRetry,
                        Modifier.onSizeChanged { card = it.height }.then(around),
                    )
                }
            }
            // centred in what is left, so that its button starts clear of the Create list button
            item {
                if (state.failed) {
                    UnreadLists(actions.onRetry, screen - taken, followed = archived > 0)
                } else {
                    NoListOfType(state.type, showAll, height = screen - taken, followed = archived > 0)
                }
            }
            if (archived > 0) {
                item(key = ARCHIVED_KEY) {
                    ArchivedRow(
                        archived,
                        onOpenArchive,
                        Modifier.onSizeChanged { row = it.height }.padding(horizontal = Spacing.l),
                    )
                }
            }
        }
    }
}

private const val NOTICE_KEY = "partial read notice"
private const val ARCHIVED_KEY = "archived row"

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun NoticedRowsPreview() {
    val rows = listOf(ListRow("a", "Indk\u00F8b", Progress(2, 11), Sharing.Private))
    TallyTheme {
        val state = ListsUiState.Loaded(rows, partialNotice = PartialNotice(1))
        Rows(state, ListsActions({}, {}, {}, {}, {}), onOpenList = {}, onOpenArchive = {}, room = Spacing.xl)
    }
}
