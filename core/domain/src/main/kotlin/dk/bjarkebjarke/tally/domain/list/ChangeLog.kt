package dk.bjarkebjarke.tally.domain.list

import java.time.Instant

/**
 * What is read of one log so far (H7, H9, H20): its document's [uid] (null: closed) and [until], the [entries] read,
 * the newest of the log, in any order, and whether it has [more]. A log with [more] holds back the lines it may still
 * have something above, all of them while nothing of it is read. Pass false for one that has more only to show what the
 * phone holds offline (H22): the caller then sets [ChangeLogPage.older] itself and says that changes may be missing.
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
 * been looked through, when one of them is still unread below it (null also while no such time is known).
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
    ): ChangeLogPage {
        // The log that holds the lines back: of those with entries unread, the one that can have the newest.
        val holder =
            logs
                .mapNotNull { log -> unreadBelow(viewer, log)?.let { log to it } }
                .maxByOrNull { it.second }
        val visible =
            merge(viewer, logs).takeWhile { holder == null || Place(it.logId, it.entry) >= holder.second }
        val target = before + PAGE
        val shown = visible.take(target)
        val next = holder?.first?.id?.takeIf { visible.size < target && (reads[it] ?: 0) < READS }
        return ChangeLogPage(
            shown = shown,
            next = next,
            older = holder != null || visible.size > shown.size,
            lookedTo = holder?.second?.at?.takeIf { it != Instant.MAX },
        )
    }

    /**
     * The changes of [logs] that [viewer] is shown (H19), newest first: by time, then log id, then entry id, an entry
     * not yet confirmed before all times. Moves are left out (H12). A closed log keeps its place, only its names go.
     * [logs] are those that [LogViewer.range] lets [viewer] read: it is not asked again here. Of logs read in part
     * ([page]) it is the merge of what is read.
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
            }.sortedByDescending { Place(it.logId, it.entry) }

    /**
     * The newest place an entry of [log] that [viewer] may still read can have: its unread ones are all older than the
     * oldest read, or than `until` in a closed log. Null when there is nothing more to read.
     */
    private fun unreadBelow(
        viewer: LogViewer,
        log: ReadLog,
    ): Place? {
        if (!log.more || viewer.range(log.uid, log.until) == LogRange.None) return null
        val oldest = log.entries.minOfOrNull { Place(log.id, it) }
        return when {
            oldest == null -> Place(log.until ?: Instant.MAX, AFTER_EVERY_ID, "")

            // My own log is read whole, but the rest of it is from before the share: none of it is shown.
            viewer.sees(oldest.at) -> oldest

            else -> null
        }
    }

    private const val AFTER_EVERY_ID = "\uffff"
}

/** Where an entry stands in the merged log: by time, then log id, then entry id; an unconfirmed one after all times. */
private data class Place(
    val at: Instant,
    val logId: String,
    val entryId: String,
) : Comparable<Place> {
    constructor(logId: String, entry: LogEntry) : this(entry.at ?: Instant.MAX, logId, entry.id)

    override fun compareTo(other: Place): Int = compareValuesBy(this, other, Place::at, Place::logId, Place::entryId)
}
