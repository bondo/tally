package dk.bjarkebjarke.tally.home

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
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
import dk.bjarkebjarke.tally.domain.list.ListSort
import dk.bjarkebjarke.tally.domain.list.ListTypeFilter

/**
 * The sort and filter icon and its menu: Last opened and Name (LIST-01.6), then the types to show (LIST-07), the
 * current one of each group marked and selected.
 */
@Composable
internal fun SortMenu(
    current: ListSort,
    onSort: (ListSort) -> Unit,
    type: ListTypeFilter,
    onShowType: (ListTypeFilter) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    IconButton({ open = true }) {
        Icon(painterResource(R.drawable.ic_sort), stringResource(R.string.lists_sort))
    }
    DropdownMenu(open, { open = false }) {
        ListSort.entries.forEach { sort ->
            DropdownMenuItem(
                text = {
                    Text(
                        stringResource(
                            if (sort == ListSort.NAME) R.string.lists_sort_name else R.string.lists_sort_last_opened,
                        ),
                    )
                },
                onClick = {
                    open = false
                    onSort(sort)
                },
                modifier = Modifier.semantics { selected = sort == current },
                trailingIcon = {
                    if (sort == current) Icon(painterResource(R.drawable.ic_check), null)
                },
            )
        }
        ListTypeMenuGroup(type) {
            open = false
            onShowType(it)
        }
    }
}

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

/** The chip above the lists while [filter] is on (LIST-07.1); a tap shows every type (LIST-07.2). */
@Composable
internal fun ListTypeChip(
    filter: ListTypeFilter,
    onShowAll: () -> Unit,
) {
    val showAll = stringResource(R.string.lists_show_all)
    FilterChip(
        true,
        onShowAll,
        { Text(stringResource(filter.label())) },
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
) {
    CentredMessage {
        Text(
            stringResource(
                if (filter == ListTypeFilter.PLAIN) R.string.lists_none_plain else R.string.lists_none_collection,
            ),
            Modifier.semantics { heading() },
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
                ListTypeMenuGroup(ListTypeFilter.COLLECTION) {}
                ListTypeChip(ListTypeFilter.COLLECTION) {}
            }
        }
    }
}

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun NoListOfTypePreview() {
    TallyTheme {
        Surface { NoListOfType(ListTypeFilter.PLAIN) {} }
    }
}
