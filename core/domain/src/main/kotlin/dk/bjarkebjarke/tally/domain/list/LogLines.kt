package dk.bjarkebjarke.tally.domain.list

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** A year before and after an edit; null: not set. */
data class YearChange(
    val from: Int?,
    val to: Int?,
)

/** What one line of the log of changes says was done, for a screen to word (flow.md 5.2). */
sealed interface LineWhat {
    data class Added(
        val item: ItemValues,
    ) : LineWhat

    /** An item that an Undo or a Redo brought back. */
    data class PutBack(
        val item: ItemValues,
    ) : LineWhat

    data class Removed(
        val name: String,
    ) : LineWhat

    data class Checked(
        val name: String,
        val have: Boolean,
    ) : LineWhat

    /** A new name, also with years that changed with it. */
    data class Renamed(
        val from: String,
        val to: String,
        val releaseYear: YearChange?,
        val reReleaseYear: YearChange?,
    ) : LineWhat

    /** Years only, or a change of a kind this version does not know; [name] null: something in the list. */
    data class Changed(
        val name: String?,
        val releaseYear: YearChange?,
        val reReleaseYear: YearChange?,
    ) : LineWhat

    data class ListRenamed(
        val from: String,
        val to: String,
    ) : LineWhat
}

/** One change on the screen; [at] null: not sent yet. */
data class LogLine(
    val logId: String,
    val entryId: String,
    val at: Instant?,
    val mark: StepMark?,
    val what: LineWhat,
)

/** The kinds of change of which many in a row are one line (H21). */
enum class RunKind { Ticked, Unticked, Added, Removed }

/** A row of the log, top to bottom. */
sealed interface LogRow {
    /** The heading of the day in the phone's time zone; null: not sent yet. */
    data class Day(
        val date: LocalDate?,
    ) : LogRow

    /** The creator's divider: only they see what is below, from before the share of [sharedOn]. */
    data class OnlyYou(
        val sharedOn: LocalDate,
    ) : LogRow

    data class Single(
        val who: Who,
        val line: LogLine,
    ) : LogRow

    /** Three or more in a row, newest first; [complete] false: older ones may still belong to it. */
    data class Run(
        val who: Who,
        val kind: RunKind,
        val lines: List<LogLine>,
        val complete: Boolean,
    ) : LogRow
}

/** What stands below the last row (H19, H20). */
sealed interface LogEnd {
    /** There may be older changes; [lookedTo] as [ChangeLogPage.lookedTo]. */
    data class More(
        val lookedTo: Instant?,
    ) : LogEnd

    data class SinceShare(
        val date: LocalDate,
    ) : LogEnd

    /** The log starts on [date] and nothing older was recorded; null: there is no date to name. */
    data class SinceStart(
        val date: LocalDate?,
    ) : LogEnd
}

data class LogText(
    val rows: List<LogRow>,
    val end: LogEnd,
)

/** The lines of the log of changes, from the changes a page shows (M3.md H17 to H21). */
object LogLines {
    /** The fewest changes that are one line. */
    private const val RUN = 3

    /**
     * [historyPrivate]: the list had recorded changes when it was shared; [firstRecord]: the earliest `since` of the
     * list's logs, null when there is none.
     */
    fun of(
        page: ChangeLogPage,
        viewer: LogViewer,
        historyPrivate: Boolean,
        firstRecord: Instant?,
        zone: ZoneId,
    ): LogText {
        // A move is never a line (H12).
        val changes = page.shown.filter { it.entry.what != LoggedWhat.Move }
        return LogText(
            rows(changes, page.older, viewer, zone),
            end(page.copy(shown = changes), viewer, historyPrivate, firstRecord, zone),
        )
    }

    private fun rows(
        changes: List<LoggedChange>,
        older: Boolean,
        viewer: LogViewer,
        zone: ZoneId,
    ): List<LogRow> {
        // Where the creator's divider goes: the share of a list that is shared now.
        val share = viewer.historyFrom.takeIf { viewer.me == viewer.creator && viewer.members.isNotEmpty() }
        val placed =
            changes.map { change ->
                val at = change.entry.at
                Placed(change, at?.atZone(zone)?.toLocalDate(), share != null && at != null && at < share)
            }
        val rows = mutableListOf<LogRow>()
        var start = 0
        while (start < placed.size) {
            val first = placed[start]
            val previous = placed.getOrNull(start - 1)
            if (share != null && first.beforeShare && previous?.beforeShare != true) {
                rows += LogRow.OnlyYou(share.atZone(zone).toLocalDate())
            }
            if (previous == null || previous.day != first.day) rows += LogRow.Day(first.day)
            var end = start + 1
            while (end < placed.size && placed[end].joins(first)) end++
            rows += sameRows(placed.subList(start, end), complete = end < placed.size || !older)
            start = end
        }
        return rows
    }

    /** The rows of [same], neighbours that may be one line: that line from [RUN] on, else one each. */
    private fun sameRows(
        same: List<Placed>,
        complete: Boolean,
    ): List<LogRow> {
        val kind = same.first().kind
        return if (kind != null && same.size >= RUN) {
            listOf(LogRow.Run(same.first().change.who, kind, same.map { line(it.change) }, complete))
        } else {
            same.map { LogRow.Single(it.change.who, line(it.change)) }
        }
    }

    private class Placed(
        val change: LoggedChange,
        val day: LocalDate?,
        val beforeShare: Boolean,
    ) {
        val kind: RunKind? = runKind(change.entry)

        fun joins(first: Placed) =
            kind != null &&
                kind == first.kind &&
                change.who == first.change.who &&
                day == first.day &&
                beforeShare == first.beforeShare
    }

    /** The kind of run [entry] can be part of; an Undo or a Redo is in none. */
    private fun runKind(entry: LogEntry): RunKind? {
        if (entry.mark != null) return null
        return when (val what = entry.what) {
            is LoggedWhat.Add -> {
                RunKind.Added
            }

            is LoggedWhat.Removal -> {
                RunKind.Removed
            }

            is LoggedWhat.Check -> {
                when {
                    entry.itemName == null -> null
                    what.have -> RunKind.Ticked
                    else -> RunKind.Unticked
                }
            }

            else -> {
                null
            }
        }
    }

    private fun line(change: LoggedChange): LogLine {
        val entry = change.entry
        return LogLine(change.logId, entry.id, entry.at, entry.mark, words(entry))
    }

    private fun words(entry: LogEntry): LineWhat =
        when (val what = entry.what) {
            is LoggedWhat.Add -> {
                if (entry.mark == null) LineWhat.Added(what.item) else LineWhat.PutBack(what.item)
            }

            is LoggedWhat.Removal -> {
                LineWhat.Removed(what.item.fields.name)
            }

            is LoggedWhat.Check -> {
                entry.itemName?.let { LineWhat.Checked(it, what.have) } ?: LineWhat.Changed(null, null, null)
            }

            is LoggedWhat.Edit -> {
                edit(what, entry.itemName)
            }

            is LoggedWhat.ListRenamed -> {
                LineWhat.ListRenamed(what.from, what.to)
            }

            // A move gets no line: [of] leaves it out.
            LoggedWhat.Move, LoggedWhat.Unknown -> {
                LineWhat.Changed(entry.itemName, null, null)
            }
        }

    private fun edit(
        what: LoggedWhat.Edit,
        name: String?,
    ): LineWhat {
        val (before, after) = what
        val release = years(before.releaseYear, after.releaseYear)
        val reRelease = years(before.reReleaseYear, after.reReleaseYear)
        return if (before.name != after.name) {
            LineWhat.Renamed(before.name, after.name, release, reRelease)
        } else {
            LineWhat.Changed(name, release, reRelease)
        }
    }

    private fun years(
        from: Int?,
        to: Int?,
    ) = if (from == to) null else YearChange(from, to)

    private fun end(
        page: ChangeLogPage,
        viewer: LogViewer,
        historyPrivate: Boolean,
        firstRecord: Instant?,
        zone: ZoneId,
    ): LogEnd {
        val from = viewer.historyFrom
        val date = { at: Instant -> at.atZone(zone).toLocalDate() }
        return when {
            page.older -> LogEnd.More(page.lookedTo)

            historyPrivate && from != null && viewer.me != viewer.creator -> LogEnd.SinceShare(date(from))

            // An empty log names no date.
            page.shown.isEmpty() -> LogEnd.SinceStart(null)

            else -> LogEnd.SinceStart(listOfNotNull(firstRecord, from).minOrNull()?.let(date))
        }
    }
}
