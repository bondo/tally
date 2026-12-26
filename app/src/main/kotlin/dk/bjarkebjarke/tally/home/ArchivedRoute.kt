package dk.bjarkebjarke.tally.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import dk.bjarkebjarke.tally.ReportShown
import dk.bjarkebjarke.tally.domain.connectivity.BannerState
import dk.bjarkebjarke.tally.openlist.HomeNotice
import dk.bjarkebjarke.tally.openlist.OpenListNotice

/**
 * The archived lists above the home (LIST-06.2): it counts as a Lists screen showing ([ListsActions.onShown]), and
 * their order is held during a transition as the home's is.
 */
@Composable
internal fun ArchivedRoute(
    lists: ListsUiState,
    actions: ListsActions,
    notice: HomeNotice?,
    onOpenList: (String) -> Unit,
    onBack: () -> Unit,
) {
    ReportShown(actions.onShown)
    val away = if (lists is ListsUiState.Loaded) lists.copy(rows = lists.archived) else lists
    val shown = heldListRows(away) as? ListsUiState.Loaded
    ArchivedListsScreen(
        shown?.rows.orEmpty(),
        onBack,
        onOpenList,
        banner = shown?.banner ?: BannerState.None,
        notice = notice,
    )
}

/**
 * LIST-06.4: while the Archived screen is [open] (also under a list) with no archived list left, [onClose]; also when a
 * read that failed gives none, as the Lists screen then offers to try again. It also closes when [notice] comes to
 * say that a list was archived: its menu leads to the Lists screen, wherever the list was opened from (LIST-06.1).
 */
@Composable
internal fun CloseWhenNoneArchived(
    open: Boolean,
    lists: ListsUiState,
    notice: HomeNotice?,
    onClose: () -> Unit,
) {
    SideEffect(notice) { if (notice?.notice is OpenListNotice.ListArchived) onClose() }
    if (open && lists is ListsUiState.Loaded && lists.archived.isEmpty()) SideEffect(onClose)
}
