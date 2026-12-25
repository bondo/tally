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
    fun of(
        page: ChangeLogPage,
        viewer: LogViewer,
        historyPrivate: Boolean,
        firstRecord: Instant?,
        zone: ZoneId,
    ): LogText = error("not built yet: $page $viewer $historyPrivate $firstRecord $zone")
}
