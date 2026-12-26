package dk.bjarkebjarke.tally.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewFontScale
import androidx.compose.ui.tooling.preview.PreviewLightDark
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.Sizes
import dk.bjarkebjarke.tally.Spacing
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.connectivity.OfflineBanner
import dk.bjarkebjarke.tally.domain.connectivity.BannerState
import dk.bjarkebjarke.tally.domain.list.ListRow
import dk.bjarkebjarke.tally.domain.list.Progress
import dk.bjarkebjarke.tally.domain.list.Sharing
import dk.bjarkebjarke.tally.openlist.HomeNotice
import dk.bjarkebjarke.tally.openlist.NoticeSnackbar

const val ARCHIVED_TAG = "archived_lists"

/** The last row of the Lists screen (LIST-06.2, wireframe 03): no card, with the number of archived lists. */
@Composable
internal fun ArchivedRow(
    count: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spoken = pluralStringResource(R.plurals.lists_archived_row_description, count, count)
    Surface(
        onClick,
        modifier.fillMaxWidth().heightIn(min = Sizes.listRowMin),
        shape = MaterialTheme.shapes.large,
        color = Color.Transparent,
    ) {
        // no inset of its own: the icon and the chevron line up with the edges of the cards
        Row(
            Modifier.padding(vertical = Spacing.m),
            horizontalArrangement = Arrangement.spacedBy(Spacing.l),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val quiet = MaterialTheme.colorScheme.onSurfaceVariant
            Icon(painterResource(R.drawable.ic_archive), null, tint = quiet)
            Text(
                stringResource(R.string.lists_archived_row, count),
                Modifier.weight(1f).semantics { contentDescription = spoken },
                color = quiet,
                style = MaterialTheme.typography.bodyLarge,
            )
            Icon(painterResource(R.drawable.ic_chevron_right), null, tint = quiet)
        }
    }
}

/**
 * The archived lists (LIST-06.2, wireframe 53): the rows of the Lists screen, in the order given, with [onBack] and no
 * Create list button. [banner] and [notice] show as on the Lists screen.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArchivedListsScreen(
    rows: List<ListRow>,
    onBack: () -> Unit,
    onOpenList: (String) -> Unit,
    modifier: Modifier = Modifier,
    banner: BannerState = BannerState.None,
    notice: HomeNotice? = null,
) {
    val snackbar = remember { SnackbarHostState() }
    NoticeSnackbar(snackbar, notice?.notice, {}, { notice?.onOver() }, key = notice)
    Scaffold(
        modifier.testTag(ARCHIVED_TAG),
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.lists_archived_title), Modifier.semantics { heading() }) },
                navigationIcon = {
                    IconButton(onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), stringResource(R.string.open_list_back))
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (banner != BannerState.None) OfflineBanner(banner)
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = Spacing.l, vertical = Spacing.s),
                verticalArrangement = Arrangement.spacedBy(Spacing.s),
            ) {
                items(rows, key = { it.id }) { row -> ListRowCard(row) { onOpenList(row.id) } }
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
    TallyTheme { ArchivedListsScreen(rows, {}, {}) }
}

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun ArchivedRowPreview() {
    TallyTheme { Surface { ArchivedRow(2, {}) } }
}
