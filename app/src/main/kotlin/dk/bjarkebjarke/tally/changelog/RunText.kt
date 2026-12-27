package dk.bjarkebjarke.tally.changelog

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.res.stringResource
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.domain.list.LogLine
import dk.bjarkebjarke.tally.domain.list.LogRow
import java.time.LocalDate
import java.time.ZoneId

/** The folded line for many in a row: what was done, the newest names, and from when to when (null: not sent). */
internal data class RunText(
    val what: String,
    val names: String,
    val time: String? = null,
)

@Composable
@ReadOnlyComposable
internal fun runText(
    run: LogRow.Run,
    names: Map<String, String>,
    zone: ZoneId,
): RunText = RunText(stub(run.kind.name), names.size.toString(), zone.id)

@Composable
@ReadOnlyComposable
internal fun unfoldedText(
    line: LogLine,
    zone: ZoneId,
): LineText = LineText(stub(line.entryId), time = zone.id)

@Composable
@ReadOnlyComposable
internal fun dayText(
    date: LocalDate?,
    today: LocalDate,
): String = stub("$date $today")

@Composable
@ReadOnlyComposable
private fun stub(of: String): String = stringResource(R.string.log_item_ticked) + of
