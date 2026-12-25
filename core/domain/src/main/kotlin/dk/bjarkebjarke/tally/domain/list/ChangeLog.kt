package dk.bjarkebjarke.tally.domain.list

import java.time.Instant

/** One log as read, whole: its document's [uid] (null: closed) and its [entries], in any order. */
data class ReadLog(
    val id: String,
    val uid: String?,
    val entries: List<LogEntry>,
)

/** Several logs of a list in one order (M3.md H20). */
object ChangeLog {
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
