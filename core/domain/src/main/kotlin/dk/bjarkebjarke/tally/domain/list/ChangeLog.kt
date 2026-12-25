package dk.bjarkebjarke.tally.domain.list

import java.time.Instant

/**
 * What is read of one log so far (H7, H9, H20): its document's [uid] (null: closed) and [until], the [entries] read,
 * the newest of the log, in any order, and whether it has [more]. A log with [more] holds back the lines it may still
 * have something above, all of them while nothing of it is read: pass false for one that cannot be read now (offline,
 * refused).
 */
data class ReadLog(
    val id: String,
    val uid: String?,
    val entries: List<LogEntry>,
    val until: Instant? = null,
    val more: Boolean = false,
)

/**
 * The log of changes as far as it can be shown: [shown], newest first; [next], the log to read for this page, null when
 * the page is done; [older], whether there may be more than [shown]; [lookedTo], the time down to which the logs have
 * been looked through, when one of them is still unread below it.
 */
data class ChangeLogPage(
    val shown: List<LoggedChange>,
    val next: String?,
    val older: Boolean,
    val lookedTo: Instant?,
)

/** Several logs of a list, merged by time and read a page at a time (M3.md H20). */
object ChangeLog {
    /** The changes one page adds. */
    const val PAGE = 20

    /** The entries one read of a log asks for. */
    const val READ = 10

    /** How often one page reads one log at most. */
    const val READS = 5

    /**
     * The page of [logs] for [viewer]. [before]: the lines shown when "Show older" was tapped, 0 for the first page;
     * [reads]: how often this page has read each log.
     */
    fun page(
        viewer: LogViewer,
        logs: List<ReadLog>,
        before: Int = 0,
        reads: Map<String, Int> = emptyMap(),
    ): ChangeLogPage = error("M3-24.2.2 is not written: $viewer $logs $before $reads")

    /**
     * The changes of [logs] that [viewer] is shown (H19), newest first: by time, then log id, then entry id, an entry
     * not yet confirmed before all times. Moves are left out (H12). A closed log keeps its place, only its names go.
     * [logs] are those that [LogViewer.range] lets [viewer] read: it is not asked again here.
     */
    fun merge(
        viewer: LogViewer,
        logs: List<ReadLog>,
    ): List<LoggedChange> =
        logs
            .flatMap { log ->
                log.entries
                    .filter { it.what != LoggedWhat.Move && viewer.sees(it.at) }
                    .map { LoggedChange(viewer.who(log.uid, it.at), log.id, it) }
            }.sortedWith(newestFirst)

    private val newestFirst =
        compareBy<LoggedChange, Instant?>(nullsLast()) { it.entry.at }
            .thenBy { it.logId }
            .thenBy { it.entry.id }
            .reversed()
}
