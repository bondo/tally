package dk.bjarkebjarke.tally.openlist

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewFontScale
import androidx.compose.ui.tooling.preview.PreviewLightDark
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.Spacing
import dk.bjarkebjarke.tally.SummaryIconSize
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.list.ItemFilter

/**
 * The open list's two filter chips, "Missing" and "Have" (M2-170; wireframes 05 and 22): a tap turns one on in place of
 * the other, and a tap on the [active] one shows everything.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ItemFilterChips(
    active: ItemFilter,
    onFilter: (ItemFilter) -> Unit,
) {
    FlowRow(
        Modifier.padding(top = Spacing.s),
        horizontalArrangement = Arrangement.spacedBy(Spacing.s),
    ) {
        listOf(
            ItemFilter.MISSING to R.string.open_list_filter_missing,
            ItemFilter.HAVE to R.string.open_list_filter_have,
        ).forEach { (own, label) ->
            val on = active == own
            FilterChip(
                on,
                { onFilter(if (on) ItemFilter.ALL else own) },
                { Text(stringResource(label)) },
                leadingIcon =
                    if (on) {
                        { Icon(painterResource(R.drawable.ic_check), null, Modifier.size(SummaryIconSize)) }
                    } else {
                        null
                    },
            )
        }
    }
}

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun ItemFilterChipsPreview() {
    TallyTheme {
        Surface { ItemFilterChips(ItemFilter.MISSING) {} }
    }
}
