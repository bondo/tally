package dk.bjarkebjarke.tally.changelog

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.focusable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewFontScale
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.Dp
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.Sizes
import dk.bjarkebjarke.tally.Spacing
import dk.bjarkebjarke.tally.StayAtTop
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.list.LineWhat
import dk.bjarkebjarke.tally.domain.list.LogEnd
import dk.bjarkebjarke.tally.domain.list.LogLine
import dk.bjarkebjarke.tally.domain.list.LogRow
import dk.bjarkebjarke.tally.domain.list.LogText
import dk.bjarkebjarke.tally.domain.list.RunKind
import dk.bjarkebjarke.tally.domain.list.StepMark
import dk.bjarkebjarke.tally.domain.list.Who
import java.time.LocalDate
import java.time.ZoneId

/** Room under "Show older", so that the message of a tap on it does not cover the button. */
internal val LogRoomBelow = Sizes.fab * 3

/**
 * The scrolling lines of the log of changes (flow.md 5.2, wireframes 58 to 65 and 69): the list's name, the rows of
 * [text] and, below them, where the log starts or "Show older" ([older]). [names] holds the members' names by uid.
 * [addedNothing]: the last "Show older" added no line, so the log says how far back it has looked.
 * [notice] stands first and scrolls away with the lines. The row with the line [focusLine] ([lineKey]) is brought into
 * view and gets the focus; [onFocus] then. [below] is the room under the last row.
 */
@Composable
internal fun ChangeLogLines(
    text: LogText,
    listName: String,
    names: Map<String, String>,
    zone: ZoneId,
    today: LocalDate,
    onShowOlder: () -> Unit,
    onFocus: () -> Unit,
    modifier: Modifier = Modifier,
    older: OlderButton = OlderButton.On,
    addedNothing: Boolean = false,
    notice: (@Composable () -> Unit)? = null,
    focusLine: String? = null,
    below: Dp = LogRoomBelow,
) {
    // The lines of the unfolded runs: a run stays unfolded when older ones join it.
    var unfolded by rememberSaveable { mutableStateOf(listOf<String>()) }
    val scroll = rememberLazyListState()
    StayAtTop(scroll, notice != null)
    val focus = rowFocus(focusLine, text, scroll, above = if (notice == null) 1 else 2, onFocus)
    LazyColumn(modifier.fillMaxSize(), scroll, PaddingValues(bottom = below)) {
        notice?.let { item("notice") { it() } }
        item("list") {
            Text(
                listName,
                Modifier.padding(start = Spacing.l, top = Spacing.s, end = Spacing.l),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        items(text.rows, key = ::rowKey) { row ->
            val here = focus.requester.takeIf { rowKey(row) == focus.row }
            when (row) {
                is LogRow.Day -> {
                    DayHeading(dayText(row.date, today))
                }

                is LogRow.OnlyYou -> {
                    Note(R.drawable.ic_lock, divider = true) { NoteText(onlyYouText(row)) }
                }

                is LogRow.Single -> {
                    SingleLine(row, names, zone, here)
                }

                is LogRow.Run -> {
                    val keys = row.lines.map(::lineKey)
                    val open = keys.any { it in unfolded }
                    RunLine(
                        row,
                        names,
                        zone,
                        open,
                        { unfolded = if (open) unfolded - keys.toSet() else unfolded + keys },
                        here,
                        focus.line,
                    )
                }
            }
        }
        item("end") { End(text, zone, today, older, addedNothing, onShowOlder) }
    }
}

/** The row that can be asked to take the focus, and the line of it that was asked for. */
private data class RowFocus(
    val requester: FocusRequester,
    val row: String?,
    val line: String?,
)

/**
 * Gives the row with the line [line] the focus, brought into view first ([above]: the items of the list before the
 * rows), and calls [onFocus] then. The row keeps what makes it focusable, or the focus would go.
 */
@Composable
private fun rowFocus(
    line: String?,
    text: LogText,
    scroll: LazyListState,
    above: Int,
    onFocus: () -> Unit,
): RowFocus {
    val requester = remember { FocusRequester() }
    var focusRow by rememberSaveable { mutableStateOf<String?>(null) }
    var focusKey by rememberSaveable { mutableStateOf<String?>(null) }
    val focusManager = LocalFocusManager.current
    val focused by rememberUpdatedState(onFocus)
    LaunchedEffect(line, text) {
        val index = text.rows.indexOfFirst { row -> row.lines().any { lineKey(it) == line } }
        if (index < 0) return@LaunchedEffect
        val key = rowKey(text.rows[index])
        focusRow = key
        focusKey = line
        withFrameNanos {} // the row takes the requester first
        if (scroll.layoutInfo.visibleItemsInfo.none { it.key == key }) {
            scroll.scrollToItem(index + above)
            withFrameNanos {}
        }
        focusManager.clearFocus() // a row that has the focus already says nothing when asked again
        requester.requestFocus()
        focused()
    }
    return RowFocus(requester, focusRow, focusKey)
}

/** What a line without a tap starts with to take the focus when asked ([focus]) and show it to a keyboard user. */
@Composable
internal fun Modifier.focusedLine(focus: FocusRequester?): Modifier {
    if (focus == null) return this
    val source = remember { MutableInteractionSource() }
    val asked = focusRequester(focus).focusable(interactionSource = source)
    // By touch a line without a tap shows no focus, as with Android's own views; TalkBack has it all the same.
    val shown = LocalInputModeManager.current.inputMode != InputMode.Touch
    return asked.indication(source, LocalIndication.current.takeIf { shown })
}

private fun rowKey(row: LogRow): String =
    when (row) {
        is LogRow.Day -> "day ${row.date}"
        is LogRow.OnlyYou -> "only you"
        is LogRow.Single -> lineKey(row.line)
        is LogRow.Run -> "run ${lineKey(row.lines.first())}"
    }

@Composable
private fun DayHeading(text: String) {
    Text(
        text,
        Modifier
            .fillMaxWidth()
            .padding(start = Spacing.l, top = Spacing.l, end = Spacing.l, bottom = Spacing.xs)
            .semantics { heading() },
        color = MaterialTheme.colorScheme.primary,
        style = MaterialTheme.typography.titleMedium,
    )
}

@Composable
private fun NoteText(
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

/** A sentence about the log itself, with its icon; [divider]: a line above it. */
@Composable
private fun Note(
    icon: Int,
    divider: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column {
        if (divider) HorizontalDivider(Modifier.padding(top = Spacing.s))
        Row(
            Modifier
                .semantics(mergeDescendants = true) {}
                .fillMaxWidth()
                .padding(horizontal = Spacing.l, vertical = Spacing.m),
            horizontalArrangement = Arrangement.spacedBy(Spacing.l),
        ) {
            LineIcon(icon, MaterialTheme.typography.bodyMedium)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.xs), content = content)
        }
    }
}

/** Below the last row: where the log starts, or "Show older" while there may be more (H19, H20). */
@Composable
private fun End(
    text: LogText,
    zone: ZoneId,
    today: LocalDate,
    older: OlderButton,
    addedNothing: Boolean,
    onShowOlder: () -> Unit,
) {
    val end = text.end
    if (end !is LogEnd.More) {
        Note(R.drawable.ic_history, divider = true) { endTexts(end).forEach { NoteText(it) } }
        return
    }
    Column {
        // Only moves so far, or in the last page: how far back it has looked (wireframe 65).
        val looked = if (text.rows.isEmpty() || addedNothing) lookedBackText(end, today, zone) else null
        looked?.let {
            Note(R.drawable.ic_history) { NoteText(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
        }
        if (older != OlderButton.Gone) {
            Box(Modifier.fillMaxWidth().padding(horizontal = Spacing.l), contentAlignment = Alignment.Center) {
                TextButton(onShowOlder, enabled = older == OlderButton.On) { Text(logLabels().showOlder) }
            }
        }
    }
}

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun ChangeLogLinesPreview() {
    val today = LocalDate.of(2026, 12, 10)
    val text =
        LogText(
            listOf(
                LogRow.Day(today),
                LogRow.Single(Who.Me, LogLine("a", "1", null, StepMark.Undo, LineWhat.Removed("Mælk"))),
                LogRow.Run(
                    Who.Me,
                    RunKind.Ticked,
                    listOf("Ost", "Brød", "Æg").map { LogLine("a", it, null, null, LineWhat.Checked(it, true)) },
                    complete = false,
                ),
            ),
            LogEnd.More(null),
        )
    TallyTheme {
        Surface { ChangeLogLines(text, "Indkøb", emptyMap(), ZoneId.of("Europe/Copenhagen"), today, {}, {}) }
    }
}
