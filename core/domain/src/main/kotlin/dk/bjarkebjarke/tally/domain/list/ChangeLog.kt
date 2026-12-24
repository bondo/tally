package dk.bjarkebjarke.tally.domain.list

import java.time.Instant

/** What one entry of a log did, as the log of changes tells it (M3.md H17, H18). */
sealed interface LoggedWhat {
    data class Add(
        val item: ItemValues,
    ) : LoggedWhat

    data class Removal(
        val item: ItemValues,
    ) : LoggedWhat

    /** An edit of name or years; only the fields in which [before] and [after] differ mean anything. */
    data class Edit(
        val before: ItemFields,
        val after: ItemFields,
    ) : LoggedWhat

    /** A tick, or with [have] false an untick. */
    data class Check(
        val have: Boolean,
    ) : LoggedWhat

    data class ListRenamed(
        val from: String,
        val to: String,
    ) : LoggedWhat

    /** A move in "My order" (H12): read, never listed. */
    data object Move : LoggedWhat

    /** A kind this version does not know: shown as "changed" (H17). */
    data object Unknown : LoggedWhat
}

/** Whether an entry is an Undo or a Redo (H17). */
enum class StepMark { Undo, Redo }

/**
 * One entry as a log holds it. [at] is the server's time, null while it has not confirmed the entry. [itemName]: the
 * item's name as its writer saw it (H18), null for a list's rename.
 */
data class LogEntry(
    val id: String,
    val at: Instant?,
    val what: LoggedWhat,
    val itemName: String?,
    val mark: StepMark? = null,
)

/** Whose a change is, as the log shows it (H19). */
sealed interface Who {
    data object Me : Who

    data class Member(
        val uid: String,
    ) : Who

    /** No name: the change stays, but nobody is named. */
    data object Nobody : Who
}

/** One line-to-be of the log of changes. */
data class LoggedChange(
    val who: Who,
    val logId: String,
    val entry: LogEntry,
)

/**
 * What is read of one log so far (H7, H9, H20): its document's [uid] (null: closed) and [until], the [entries] read,
 * the newest of the log, and whether it has [more].
 */
data class ReadLog(
    val id: String,
    val uid: String?,
    val until: Instant?,
    val entries: List<LogEntry>,
    val more: Boolean,
)

/** What a viewer may read of one log (H10). */
sealed interface LogRange {
    data object Whole : LogRange

    /** Only entries at or after [from]. */
    data class Since(
        val from: Instant,
    ) : LogRange

    data object Nothing : LogRange
}

/**
 * Who looks at the log of a list (H10, H19): [me], the list's [creator], its [historyFrom], and in [members] the
 * `joinedAt` of each current member of the household the list is shared with, by uid; empty while it is not shared.
 */
data class LogViewer(
    val me: String,
    val creator: String?,
    val historyFrom: Instant?,
    val members: Map<String, Instant>,
) {
    fun range(log: ReadLog): LogRange = TODO("M3-24.2 ${log.id}")

    fun who(
        uid: String?,
        at: Instant?,
    ): Who = TODO("M3-24.2 $uid $at")
}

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
    ): ChangeLogPage = TODO("M3-24.2 $viewer $logs $before $reads")
}
