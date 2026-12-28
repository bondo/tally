package dk.bjarkebjarke.tally.changelog

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewFontScale
import androidx.compose.ui.tooling.preview.PreviewLightDark
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.Sizes
import dk.bjarkebjarke.tally.Spacing
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.list.LineWhat
import dk.bjarkebjarke.tally.domain.list.LogLine
import dk.bjarkebjarke.tally.domain.list.LogRow
import dk.bjarkebjarke.tally.domain.list.RunKind
import dk.bjarkebjarke.tally.domain.list.StepMark
import dk.bjarkebjarke.tally.domain.list.Who
import dk.bjarkebjarke.tally.home.AfterSeparator
import java.time.ZoneId

/** The icon of a line, beside its first line; TalkBack reads the words only. */
@Composable
internal fun LineIcon(
    icon: Int,
    style: TextStyle = MaterialTheme.typography.bodyLarge,
) {
    val firstLine = with(LocalDensity.current) { style.lineHeight.toDp() }
    Icon(
        painterResource(icon),
        null,
        Modifier.height(firstLine).wrapContentHeight(unbounded = true).size(Sizes.icon),
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

internal fun iconOf(line: LogLine): Int =
    when (line.mark) {
        StepMark.Undo -> R.drawable.ic_undo
        StepMark.Redo -> R.drawable.ic_redo
        null -> iconOf(line.what)
    }

private fun iconOf(what: LineWhat): Int =
    when (what) {
        is LineWhat.Added, is LineWhat.PutBack -> R.drawable.ic_add
        is LineWhat.Removed -> R.drawable.ic_delete
        is LineWhat.Checked -> if (what.have) R.drawable.ic_check_box else R.drawable.ic_check_box_outline_blank
        is LineWhat.Renamed, is LineWhat.Changed, is LineWhat.ListRenamed -> R.drawable.ic_edit
    }

internal fun iconOf(kind: RunKind): Int = if (kind == RunKind.Ticked) R.drawable.ic_edit else R.drawable.ic_undo

@Composable
internal fun SingleLine(
    row: LogRow.Single,
    names: Map<String, String>,
    zone: ZoneId,
) {
    val texts = lineText(row.who, row.line, names, zone)
    LineLayout(iconOf(row.line), Modifier.semantics(mergeDescendants = true) {}) {
        Text(texts.what, style = MaterialTheme.typography.bodyLarge)
        Facts(texts.details)
        Facts(listOfNotNull(texts.time, texts.mark))
    }
}

@Composable
private fun LineLayout(
    icon: Int,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = Sizes.minTouchTarget)
            .padding(horizontal = Spacing.l, vertical = Spacing.s),
        horizontalArrangement = Arrangement.spacedBy(Spacing.l),
    ) {
        LineIcon(icon)
        Column(Modifier.weight(1f), content = content)
    }
}

/** Facts side by side: they break to a new line only between two of them. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Facts(facts: List<String>) {
    if (facts.isEmpty()) return
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    val style = MaterialTheme.typography.bodyMedium
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
        facts.forEachIndexed { index, fact ->
            if (index == 0) Small(fact) else AfterSeparator(color, style) { Small(fact) }
        }
    }
}

@Composable
private fun Small(text: String) {
    Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
}

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun SingleLinePreview() {
    val row = LogRow.Single(Who.Me, LogLine("a", "1", null, null, LineWhat.Removed("Mælk")))
    TallyTheme { Surface { SingleLine(row, emptyMap(), ZoneId.of("Europe/Copenhagen")) } }
}
