package dk.bjarkebjarke.tally.changelog

import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.domain.list.LineWhat
import dk.bjarkebjarke.tally.domain.list.LogLine
import dk.bjarkebjarke.tally.domain.list.LogRow
import dk.bjarkebjarke.tally.domain.list.RunKind
import dk.bjarkebjarke.tally.domain.list.Who
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** How many items the folded line names. */
private const val NAMED = 3

/** The folded line for many in a row: what was done, the newest names, and from when to when (null: not sent). */
internal data class RunText(
    val what: String,
    val names: String,
    val time: String? = null,
)

/** One kind's strings for me, a name and nobody: with a count, and "several" when not all are loaded. */
private class Many(
    val counted: Triple<Int, Int, Int>,
    val several: Triple<Int, Int, Int>,
)

private val TICKS =
    Many(
        Triple(R.plurals.log_ticks_you, R.plurals.log_ticks_named, R.plurals.log_ticks_nobody),
        Triple(R.string.log_ticks_several_you, R.string.log_ticks_several_named, R.string.log_ticks_several_nobody),
    )
private val UNTICKS =
    Many(
        Triple(R.plurals.log_unticks_you, R.plurals.log_unticks_named, R.plurals.log_unticks_nobody),
        Triple(
            R.string.log_unticks_several_you,
            R.string.log_unticks_several_named,
            R.string.log_unticks_several_nobody,
        ),
    )
private val ADDS =
    Many(
        Triple(R.plurals.log_adds_you, R.plurals.log_adds_named, R.plurals.log_adds_nobody),
        Triple(R.string.log_adds_several_you, R.string.log_adds_several_named, R.string.log_adds_several_nobody),
    )
private val REMOVALS =
    Many(
        Triple(R.plurals.log_removals_you, R.plurals.log_removals_named, R.plurals.log_removals_nobody),
        Triple(
            R.string.log_removals_several_you,
            R.string.log_removals_several_named,
            R.string.log_removals_several_nobody,
        ),
    )

private fun many(kind: RunKind) =
    when (kind) {
        RunKind.Ticked -> TICKS
        RunKind.Unticked -> UNTICKS
        RunKind.Added -> ADDS
        RunKind.Removed -> REMOVALS
    }

/** The folded texts of [run]; [names] holds the members' names by uid, and the times are those of [zone]. */
@Composable
@ReadOnlyComposable
internal fun runText(
    run: LogRow.Run,
    names: Map<String, String>,
    zone: ZoneId,
) = RunText(
    what = said(run, names),
    names = named(run),
    time = times(run, zone),
)

@Composable
@ReadOnlyComposable
private fun said(
    run: LogRow.Run,
    names: Map<String, String>,
): String {
    // A member whose name the caller does not have is not named.
    val name = (run.who as? Who.Member)?.let { names[it.uid] }
    val (you, member, nobody) = many(run.kind).let { if (run.complete) it.counted else it.several }
    val id =
        when {
            run.who == Who.Me -> you
            name != null -> member
            else -> nobody
        }
    val count = run.lines.size
    return when {
        !run.complete && name == null -> stringResource(id)
        !run.complete -> stringResource(id, name.orEmpty())
        name == null -> pluralStringResource(id, count, count)
        else -> pluralStringResource(id, count, name, count)
    }
}

/** The newest three names, then how many more: a number only when all are loaded. */
@Composable
@ReadOnlyComposable
private fun named(run: LogRow.Run): String {
    val (first, second, third) = run.lines.mapNotNull { itemName(it.what) }
    val more = run.lines.size - NAMED
    return when {
        more <= 0 -> stringResource(R.string.log_names_three, first, second, third)
        run.complete -> pluralStringResource(R.plurals.log_names_more_count, more, first, second, third, more)
        else -> stringResource(R.string.log_names_more, first, second, third)
    }
}

/** The item a line of a run is about; a run holds no rename, edit or list's rename. */
private fun itemName(what: LineWhat): String? =
    when (what) {
        is LineWhat.Added -> what.item.fields.name
        is LineWhat.PutBack -> what.item.fields.name
        is LineWhat.Removed -> what.name
        is LineWhat.Checked -> what.name
        is LineWhat.Renamed, is LineWhat.Changed, is LineWhat.ListRenamed -> null
    }

/** From the oldest to the newest, or the one time when they read the same. */
@Composable
@ReadOnlyComposable
private fun times(
    run: LogRow.Run,
    zone: ZoneId,
): String? {
    val newest =
        run.lines
            .first()
            .at
            ?.let { timeOf(it, zone) }
    val oldest =
        run.lines
            .last()
            .at
            ?.let { timeOf(it, zone) }
    return if (newest == null || oldest == null || oldest == newest) {
        newest
    } else {
        stringResource(R.string.log_time_range, oldest, newest)
    }
}

/** One item of an unfolded run: its name, an added one's years and "Ticked", and its time. */
@Composable
@ReadOnlyComposable
internal fun unfoldedText(
    line: LogLine,
    zone: ZoneId,
) = LineText(
    what = itemName(line.what).orEmpty(),
    details = details(line.what),
    time = line.at?.let { timeOf(it, zone) },
)

/** The heading over the changes of [date], a day of the phone; null: not sent yet. */
@Composable
@ReadOnlyComposable
internal fun dayText(
    date: LocalDate?,
    today: LocalDate,
): String =
    when (date) {
        null -> {
            stringResource(R.string.log_day_not_sent)
        }

        today -> {
            stringResource(R.string.log_day_today)
        }

        today.minusDays(1) -> {
            stringResource(R.string.log_day_yesterday)
        }

        else -> {
            val locale = textLocale()
            val skeleton = if (date.year == today.year) "EEEEdMMMM" else "EEEEdMMMMy"
            val pattern = DateFormat.getBestDateTimePattern(locale, skeleton)
            // Danish writes the days in lower case; a heading starts with a capital.
            DateTimeFormatter.ofPattern(pattern, locale).format(date).replaceFirstChar { it.titlecase(locale) }
        }
    }
