package dk.bjarkebjarke.tally.openlist

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import dk.bjarkebjarke.tally.Spacing
import dk.bjarkebjarke.tally.SummaryIconSize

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
