package dk.bjarkebjarke.tally.openlist

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewFontScale
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.Sizes
import dk.bjarkebjarke.tally.Spacing
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.Progress
import dk.bjarkebjarke.tally.domain.list.Sharing
import java.time.Instant

private val SummaryIcon = 18.dp

/** The open list's item column; tests scroll it by this tag. */
const val OPEN_LIST_ITEMS_TAG = "open_list_items"

/**
 * The open list (ITEM-04, ITEM-05; wireframes 05 and 22, M2-31.2): the list's name, "n of m" with Private or
 * Shared by, the "Show only missing" chip and the rows of [state] in the order given. A box ticks through [onSetHave]
 * without opening the item; a tap on the rest of the row is [onEditItem]. Nothing is drawn while [state] is not
 * loaded: the empty state (M2-31.3) and the item sheets (M2-32) are other tasks.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OpenListScreen(
    state: OpenListUiState,
    modifier: Modifier = Modifier,
    onBack: () -> Unit = {},
    onShowOnlyMissing: (Boolean) -> Unit = {},
    onSetHave: (String, Boolean) -> Unit = { _, _ -> },
    onEditItem: (String) -> Unit = {},
    onAddItem: () -> Unit = {},
) {
    val loaded = state as? OpenListUiState.Loaded
    Scaffold(
        modifier,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        loaded?.name.orEmpty(),
                        Modifier.semantics { heading() },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), stringResource(R.string.open_list_back))
                    }
                },
            )
        },
        floatingActionButton = {
            if (loaded != null) {
                ExtendedFloatingActionButton(onAddItem) {
                    Icon(painterResource(R.drawable.ic_add), null)
                    Spacer(Modifier.width(Spacing.s))
                    Text(stringResource(R.string.open_list_add_item))
                }
            }
        },
    ) { padding ->
        if (loaded == null) {
            Box(Modifier.fillMaxSize().padding(padding))
        } else {
            Column(Modifier.fillMaxSize().padding(padding)) {
                // The summary and the chip stay above the rows (wireframes 05 and 22): they do not scroll.
                Header(loaded, onShowOnlyMissing)
                LazyColumn(
                    Modifier.fillMaxSize().testTag(OPEN_LIST_ITEMS_TAG),
                    contentPadding = PaddingValues(bottom = Sizes.fab * 2),
                ) {
                    items(loaded.rows, key = { it.id }) { row ->
                        ItemRow(row, loaded.kind, onSetHave, onEditItem)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Header(
    state: OpenListUiState.Loaded,
    onShowOnlyMissing: (Boolean) -> Unit,
) {
    Column(Modifier.padding(horizontal = Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        val color = MaterialTheme.colorScheme.onSurfaceVariant
        val style = MaterialTheme.typography.bodyLarge
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(Spacing.s),
            verticalArrangement = Arrangement.spacedBy(Spacing.xxs),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.lists_progress, state.progress.have, state.progress.total),
                color = color,
                style = style,
            )
            Text("·", Modifier.clearAndSetSemantics {}, color = color, style = style)
            val shared = state.sharing as? Sharing.Shared
            val by = shared?.by
            Row(
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val icon = if (shared == null) R.drawable.ic_lock else R.drawable.ic_group
                Icon(painterResource(icon), null, Modifier.size(SummaryIcon), tint = color)
                Text(
                    when {
                        shared == null -> stringResource(R.string.lists_private)
                        by == null -> stringResource(R.string.lists_shared)
                        else -> stringResource(R.string.lists_shared_by, by)
                    },
                    color = color,
                    style = style,
                )
            }
        }
        FilterChip(
            state.onlyMissing,
            { onShowOnlyMissing(!state.onlyMissing) },
            { Text(stringResource(R.string.open_list_show_only_missing)) },
            Modifier.padding(bottom = Spacing.s),
            leadingIcon =
                if (state.onlyMissing) {
                    { Icon(painterResource(R.drawable.ic_check), null, Modifier.size(SummaryIcon)) }
                } else {
                    null
                },
        )
    }
}

@Composable
private fun ItemRow(
    item: ListItem,
    kind: ListKind,
    onSetHave: (String, Boolean) -> Unit,
    onEditItem: (String) -> Unit,
) {
    val label = stringResource(R.string.open_list_have_it, item.name)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = Sizes.listRowMin)
            .clickable(onClickLabel = stringResource(R.string.open_list_edit)) { onEditItem(item.id) }
            .padding(horizontal = Spacing.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(item.have, { onSetHave(item.id, it) }, Modifier.semantics { contentDescription = label })
        Column(Modifier.weight(1f).padding(vertical = Spacing.s, horizontal = Spacing.s)) {
            Text(item.name, style = MaterialTheme.typography.bodyLarge)
            val years = if (kind == ListKind.COLLECTION) years(item) else null
            if (years != null) {
                Text(
                    years,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

/** "1985", "1985 · Re-released 2015" or "Re-released 2015": each year only if set (ITEM-05); null with none. */
@Composable
@ReadOnlyComposable
private fun years(item: ListItem): String? {
    val release = item.releaseYear?.toString()
    val re = item.reReleaseYear?.let { stringResource(R.string.open_list_re_released, it) }
    return listOfNotNull(release, re).takeIf { it.isNotEmpty() }?.joinToString(" · ")
}

private const val PREVIEW_HAVE = 12
private const val PREVIEW_TOTAL = 30

private fun sample(
    id: String,
    name: String,
    have: Boolean,
    year: Int?,
    re: Int? = null,
) = ListItem(id, name, have, year, re, "u", Instant.EPOCH, Instant.EPOCH, "u")

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun OpenListScreenPreview() {
    val rows =
        listOf(
            sample("a", "Bell", true, 1984),
            sample("b", "Star", true, 1985, 2015),
            sample("c", "Heart", false, 1986),
            sample("d", "Angel with trumpet and two small stars, gold-plated", true, 1989),
        )
    TallyTheme {
        OpenListScreen(
            OpenListUiState.Loaded(
                "Christmas mobiles",
                ListKind.COLLECTION,
                Progress(PREVIEW_HAVE, PREVIEW_TOTAL),
                Sharing.Shared("Anna"),
                rows,
                false,
                false,
            ),
        )
    }
}
