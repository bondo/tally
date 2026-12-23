package dk.bjarkebjarke.tally.openlist

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewFontScale
import androidx.compose.ui.tooling.preview.PreviewLightDark
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.Spacing
import dk.bjarkebjarke.tally.SummaryIconSize
import dk.bjarkebjarke.tally.TallyTheme

/** One part of the open list's summary line: a decorative icon and the words that say it. */
@Composable
internal fun SummaryPart(
    icon: Int,
    text: String,
    color: Color,
    style: TextStyle,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(icon), null, Modifier.size(SummaryIconSize), tint = color)
        Text(text, color = color, style = style)
    }
}

/** The dot between two parts, silent for TalkBack. */
@Composable
internal fun Dot(
    color: Color,
    style: TextStyle,
) = Text("·", Modifier.clearAndSetSemantics {}, color = color, style = style)

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun SummaryPartPreview() {
    TallyTheme {
        Surface {
            val color = MaterialTheme.colorScheme.onSurfaceVariant
            val style = MaterialTheme.typography.bodyMedium
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                SummaryPart(R.drawable.ic_list, stringResource(R.string.new_list_plain), color, style)
                Dot(color, style)
                SummaryPart(R.drawable.ic_lock, stringResource(R.string.lists_private), color, style)
            }
        }
    }
}
