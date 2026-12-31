package dk.bjarkebjarke.tally.home

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewFontScale
import androidx.compose.ui.tooling.preview.PreviewLightDark
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.Spacing
import dk.bjarkebjarke.tally.SummaryIconSize
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.connectivity.OfflineBanner
import dk.bjarkebjarke.tally.domain.connectivity.BannerState
import dk.bjarkebjarke.tally.domain.list.ListTypeFilter

private fun ListTypeFilter.label(): Int =
    when (this) {
        ListTypeFilter.ALL -> R.string.lists_type_all
        ListTypeFilter.PLAIN -> R.string.lists_type_plain
        ListTypeFilter.COLLECTION -> R.string.lists_type_collection
    }

/** The sort menu's second group (LIST-07.1): Show, with every type or one, the [current] one marked and selected. */
@Composable
internal fun ColumnScope.ListTypeMenuGroup(
    current: ListTypeFilter,
    onShowType: (ListTypeFilter) -> Unit,
) {
    HorizontalDivider()
    Text(
        stringResource(R.string.lists_show),
        Modifier.padding(horizontal = Spacing.m, vertical = Spacing.s).semantics { heading() },
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.labelLarge,
    )
    ListTypeFilter.entries.forEach { filter ->
        DropdownMenuItem(
            text = { Text(stringResource(filter.label())) },
            onClick = { onShowType(filter) },
            modifier = Modifier.semantics { selected = filter == current },
            trailingIcon = {
                if (filter == current) Icon(painterResource(R.drawable.ic_check), null)
            },
        )
    }
}

/** The offline bar (SYNC-01), then the chip while a filter is on over lists; a tap shows all (LIST-07.1, .2). */
@Composable
internal fun ColumnScope.ListsHeader(
    state: ListsUiState.Loaded,
    onShowType: (ListTypeFilter) -> Unit,
) {
    if (state.banner != BannerState.None) OfflineBanner(state.banner)
    val nothing = state.rows.isEmpty() && !state.allHidden && state.archived.isEmpty()
    if (state.type != ListTypeFilter.ALL && !nothing) TypeChip(state.type, onShowType)
}

/** The chip of a filter that is on (LIST-07.1): a tap shows all types (LIST-07.2). */
@Composable
internal fun TypeChip(
    type: ListTypeFilter,
    onShowType: (ListTypeFilter) -> Unit,
) {
    val showAll = stringResource(R.string.lists_show_all)
    FilterChip(
        true,
        { onShowType(ListTypeFilter.ALL) },
        { Text(stringResource(type.label())) },
        // TalkBack reads the hint as "double-tap to Show all".
        Modifier.padding(horizontal = Spacing.l).semantics { onClick(showAll, null) },
        trailingIcon = { Icon(painterResource(R.drawable.ic_close), null, Modifier.size(SummaryIconSize)) },
    )
}

/** No list is of the type [filter] shows (LIST-07.4): not the first-use text, as the lists are there. */
@Composable
internal fun NoListOfType(
    filter: ListTypeFilter,
    onShowAll: () -> Unit,
    modifier: Modifier = Modifier,
    height: Int? = null,
    followed: Boolean = false,
) {
    CentredMessage(modifier, height, followed) {
        val message =
            when (filter) {
                ListTypeFilter.ALL -> R.string.lists_empty_title

                // not asked for: All hides no list
                ListTypeFilter.PLAIN -> R.string.lists_none_plain

                ListTypeFilter.COLLECTION -> R.string.lists_none_collection
            }
        Text(
            stringResource(message),
            Modifier.semantics {
                heading()
                liveRegion = LiveRegionMode.Polite
            },
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
        )
        OutlinedButton(onShowAll, Modifier.fillMaxWidth()) { Text(stringResource(R.string.lists_show_all)) }
    }
}

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun ListTypeViewsPreview() {
    TallyTheme {
        Surface {
            Column {
                ListTypeMenuGroup(ListTypeFilter.PLAIN) {}
                ListsHeader(ListsUiState.Loaded(emptyList(), type = ListTypeFilter.PLAIN, allHidden = true)) {}
                NoListOfType(ListTypeFilter.PLAIN, {})
            }
        }
    }
}
