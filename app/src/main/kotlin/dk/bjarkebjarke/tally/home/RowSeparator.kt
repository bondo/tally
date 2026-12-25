package dk.bjarkebjarke.tally.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.TextStyle
import dk.bjarkebjarke.tally.Spacing

/** A part of a row's second line after a dot, which wraps with it (M2-304). TalkBack does not read the dot. */
@Composable
internal fun AfterSeparator(
    color: Color,
    style: TextStyle,
    content: @Composable () -> Unit,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(Spacing.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("\u00B7", Modifier.clearAndSetSemantics { testTag = SEPARATOR_TAG }, color = color, style = style)
        content()
    }
}

/** M2-304: ListRowSeparatorTest finds the dots by it. */
internal const val SEPARATOR_TAG = "listRowSeparator"
