package dk.bjarkebjarke.tally.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewFontScale
import androidx.compose.ui.tooling.preview.PreviewLightDark
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.Sizes
import dk.bjarkebjarke.tally.Spacing
import dk.bjarkebjarke.tally.TallyTheme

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

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun ArchivedRowPreview() {
    TallyTheme { Surface { ArchivedRow(2, {}) } }
}
