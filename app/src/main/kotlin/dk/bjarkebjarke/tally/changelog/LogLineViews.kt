package dk.bjarkebjarke.tally.changelog

import androidx.compose.foundation.clickable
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.expand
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

internal fun iconOf(kind: RunKind): Int =
    when (kind) {
        RunKind.Ticked -> R.drawable.ic_check_box
        RunKind.Unticked -> R.drawable.ic_check_box_outline_blank
        RunKind.Added -> R.drawable.ic_add
        RunKind.Removed -> R.drawable.ic_delete
    }

@Composable
internal fun SingleLine(
    row: LogRow.Single,
    names: Map<String, String>,
    zone: ZoneId,
    focus: FocusRequester? = null,
) {
    val texts = lineText(row.who, row.line, names, zone)
    LineLayout(iconOf(row.line), Modifier.focusedLine(focus).semantics(mergeDescendants = true) {}) {
        Text(texts.what, style = MaterialTheme.typography.bodyLarge)
        Facts(texts.details)
        Facts(listOfNotNull(texts.time, texts.mark))
    }
}

/** Many in a row: a tap on the line unfolds its items below it and folds them again. */
@Composable
internal fun RunLine(
    run: LogRow.Run,
    names: Map<String, String>,
    zone: ZoneId,
    open: Boolean,
    onToggle: () -> Unit,
    focus: FocusRequester? = null,
    focusLine: String? = null,
) {
    // Unfolded, the line asked for has an item of its own; folded, the head stands for it.
    val inside = focus != null && open && run.lines.any { lineKey(it) == focusLine }
    val texts = runText(run, names, zone)
    Column {
        // The tap's own focus target takes the focus: it has the keys and shows it. In touch mode only when asked to.
        val asked =
            focus.takeUnless { inside }?.let { Modifier.focusRequester(it).focusProperties { canFocus = true } }
        val says =
            (asked ?: Modifier).clickable(onClick = onToggle).semantics {
                if (open) {
                    collapse {
                        onToggle()
                        true
                    }
                } else {
                    expand {
                        onToggle()
                        true
                    }
                }
            }
        LineLayout(iconOf(run.kind), says, if (open) R.drawable.ic_expand_less else R.drawable.ic_expand_more) {
            Text(texts.what, style = MaterialTheme.typography.bodyLarge)
            // Unfolded, the items below name themselves (wireframe 59).
            if (!open) Facts(listOf(texts.names))
            Facts(listOfNotNull(texts.time))
        }
        if (open) {
            run.lines.forEach { Unfolded(unfoldedText(it, zone), focus.takeIf { _ -> lineKey(it) == focusLine }) }
        }
    }
}

/** One item of an unfolded run, under the words of its line. */
@Composable
private fun Unfolded(
    texts: LineText,
    focus: FocusRequester? = null,
) {
    Column(
        Modifier
            .focusedLine(focus)
            .semantics(mergeDescendants = true) {}
            .fillMaxWidth()
            // Under the words of the line: between its two icons.
            .padding(
                start = Spacing.l + Sizes.icon + Spacing.l,
                end = Spacing.l + Sizes.icon + Spacing.l,
                bottom = Spacing.s,
            ),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.l)) {
            Text(texts.what, Modifier.weight(1f).alignByBaseline(), style = MaterialTheme.typography.bodyLarge)
            texts.time?.let { Small(it, Modifier.alignByBaseline()) }
        }
        Facts(texts.details)
    }
}

@Composable
private fun LineLayout(
    icon: Int,
    modifier: Modifier = Modifier,
    end: Int? = null,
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
        end?.let { LineIcon(it) }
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
            // The dot stands at the first line of a fact that wraps (large text).
            if (index == 0) Small(fact) else AfterSeparator(color, style, Alignment.Top) { Small(fact) }
        }
    }
}

@Composable
private fun Small(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text,
        modifier,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodyMedium,
    )
}

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun SingleLinePreview() {
    val row = LogRow.Single(Who.Me, LogLine("a", "1", null, null, LineWhat.Removed("Mælk")))
    TallyTheme { Surface { SingleLine(row, emptyMap(), ZoneId.of("Europe/Copenhagen")) } }
}
