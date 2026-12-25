package dk.bjarkebjarke.tally.home

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.TextStyle

/** The dot between two parts of a row's second line. TalkBack does not read it. */
@Composable
internal fun Separator(
    color: Color,
    style: TextStyle,
) {
    Text("\u00B7", Modifier.clearAndSetSemantics { testTag = SEPARATOR_TAG }, color = color, style = style)
}

/** M2-304: ListRowSeparatorTest finds the dots by it. */
internal const val SEPARATOR_TAG = "listRowSeparator"
