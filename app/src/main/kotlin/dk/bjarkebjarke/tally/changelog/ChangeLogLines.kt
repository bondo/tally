package dk.bjarkebjarke.tally.changelog

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewFontScale
import androidx.compose.ui.tooling.preview.PreviewLightDark
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.Spacing
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.list.LineWhat
import dk.bjarkebjarke.tally.domain.list.LogEnd
import dk.bjarkebjarke.tally.domain.list.LogLine
import dk.bjarkebjarke.tally.domain.list.LogRow
import dk.bjarkebjarke.tally.domain.list.LogText
import dk.bjarkebjarke.tally.domain.list.StepMark
import dk.bjarkebjarke.tally.domain.list.Who
import java.time.LocalDate
import java.time.ZoneId

/**
 * The scrolling lines of the log of changes (flow.md 5.2, wireframes 58, 62 to 64 and 69): the list's name and the rows
 * of [text]. [names] holds the members' names by uid.
 */
@Composable
internal fun ChangeLogLines(
    text: LogText,
    listName: String,
    names: Map<String, String>,
    zone: ZoneId,
    today: LocalDate,
    onShowOlder: () -> Unit,
    modifier: Modifier = Modifier,
    older: OlderButton = OlderButton.On,
) {
    LazyColumn(modifier.fillMaxSize().clickable(enabled = older == OlderButton.Gone, onClick = onShowOlder)) {
        item("list") {
            Text(
                listName,
                Modifier.padding(horizontal = Spacing.l),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        items(text.rows, key = ::rowKey) { row ->
            when (row) {
                is LogRow.Day -> {
                    DayHeading(dayText(row.date, today))
                }

                is LogRow.OnlyYou -> {
                    OnlyYouNote(onlyYouText(row))
                }

                is LogRow.Single -> {
                    SingleLine(row, names, zone)
                }

                is LogRow.Run -> {
                    // Many in a row: M3-24.5.6, before anything shows the log.
                }
            }
        }
    }
}

private fun lineKey(line: LogLine) = "${line.logId}/${line.entryId}"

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

/** The creator's divider: a line, and that only they see what is below. */
@Composable
private fun OnlyYouNote(text: String) {
    Column {
        HorizontalDivider(Modifier.padding(top = Spacing.s))
        Row(
            Modifier
                .semantics(mergeDescendants = true) {}
                .fillMaxWidth()
                .padding(horizontal = Spacing.l, vertical = Spacing.m),
            horizontalArrangement = Arrangement.spacedBy(Spacing.l),
        ) {
            val style = MaterialTheme.typography.bodyMedium
            LineIcon(R.drawable.ic_lock, style)
            Text(text, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant, style = style)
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
            ),
            LogEnd.SinceStart(null),
        )
    TallyTheme {
        Surface { ChangeLogLines(text, "Indkøb", emptyMap(), ZoneId.of("Europe/Copenhagen"), today, {}) }
    }
}
