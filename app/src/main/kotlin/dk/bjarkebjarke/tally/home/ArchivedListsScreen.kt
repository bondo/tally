package dk.bjarkebjarke.tally.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewFontScale
import androidx.compose.ui.tooling.preview.PreviewLightDark
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.ScreenTitle
import dk.bjarkebjarke.tally.Spacing
import dk.bjarkebjarke.tally.StayAtTop
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.connectivity.BottomBar
import dk.bjarkebjarke.tally.connectivity.BringingClearOfBar
import dk.bjarkebjarke.tally.connectivity.WaitAnnouncement
import dk.bjarkebjarke.tally.connectivity.WaitingSign
import dk.bjarkebjarke.tally.connectivity.WithOfflineBarRoom
import dk.bjarkebjarke.tally.connectivity.underBar
import dk.bjarkebjarke.tally.domain.connectivity.BannerState
import dk.bjarkebjarke.tally.domain.list.ListRow
import dk.bjarkebjarke.tally.domain.list.ListTypeFilter
import dk.bjarkebjarke.tally.domain.list.Progress
import dk.bjarkebjarke.tally.domain.list.Sharing
import dk.bjarkebjarke.tally.openlist.HomeNotice
import dk.bjarkebjarke.tally.openlist.NoticeSnackbar
import dk.bjarkebjarke.tally.openlist.NoticeSnackbarHost

const val ARCHIVED_TAG = "archived_lists"

/**
 * The archived lists (LIST-06.2, wireframe 53): the rows of the Lists screen, in the order given, with [onBack] and no
 * Create list button. [banner], the chip of a [type] filter ([onShowType]) and [notice] show as on the Lists screen.
 * Offline the bar lies over the bottom, and the rows have its room under them at all times (M2-412.2.1); changes that
 * wait online show as [WaitingSign] (M2-412.3).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArchivedListsScreen(
    rows: List<ListRow>,
    onBack: () -> Unit,
    onOpenList: (String) -> Unit,
    onShowType: (ListTypeFilter) -> Unit,
    modifier: Modifier = Modifier,
    banner: BannerState = BannerState.None,
    notice: HomeNotice? = null,
    type: ListTypeFilter = ListTypeFilter.ALL,
    waitAnnouncement: WaitAnnouncement? = null,
) {
    val snackbar = remember { SnackbarHostState() }
    NoticeSnackbar(snackbar, notice?.notice, {}, { notice?.onOver() }, key = notice)
    Scaffold(
        modifier.testTag(ARCHIVED_TAG),
        snackbarHost = { NoticeSnackbarHost(snackbar) },
        bottomBar = { BottomBar(banner) },
        topBar = {
            TopAppBar(
                title = { ScreenTitle(stringResource(R.string.lists_archived_title)) },
                actions = { WaitingSign(banner, waitAnnouncement) },
                navigationIcon = {
                    IconButton(onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), stringResource(R.string.open_list_back))
                    }
                },
            )
        },
    ) { padding ->
        WithOfflineBarRoom(Modifier.fillMaxSize().underBar(padding)) { room ->
            BringingClearOfBar(room.takeIf { banner == BannerState.Offline }) {
                Column(Modifier.fillMaxSize()) {
                    if (type != ListTypeFilter.ALL) TypeChip(type, onShowType)
                    val scroll = rememberLazyListState()
                    // only with rows: those read after a restore are not a new first row
                    if (rows.isNotEmpty()) StayAtTop(scroll, rows.first().id)
                    LazyColumn(
                        Modifier.fillMaxSize(),
                        state = scroll,
                        contentPadding =
                            PaddingValues(Spacing.l, Spacing.s, Spacing.l, Spacing.s + room),
                        verticalArrangement = Arrangement.spacedBy(Spacing.s),
                    ) {
                        items(rows, key = { it.id }) { row -> ListRowCard(row) { onOpenList(row.id) } }
                    }
                }
            }
        }
    }
}

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun ArchivedListsScreenPreview() {
    val rows = listOf(ListRow("a", "Sommerferie", Progress(3, 9), Sharing.Private))
    TallyTheme { ArchivedListsScreen(rows, {}, {}, {}) }
}
