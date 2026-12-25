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

/** What a viewer may read of one log (H10). */
sealed interface LogRange {
    data object Whole : LogRange

    /** Only entries at or after [from]. */
    data class Since(
        val from: Instant,
    ) : LogRange

    data object None : LogRange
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
    /** What I may read of the log whose document holds [uid] (null: closed) and [until]. */
    fun range(
        uid: String?,
        until: Instant?,
    ): LogRange {
        val from = historyFrom
        return when {
            // My own open log is read whole, without a range, so that what is not sent yet is in it (H10).
            me == creator || uid == me -> LogRange.Whole

            from == null || (uid == null && until?.isBefore(from) == true) -> LogRange.None

            else -> LogRange.Since(from)
        }
    }

    /** Whether a change at [at] is shown, of a log that [range] lets me read (H19). */
    internal fun sees(at: Instant?): Boolean = me == creator || at == null || !at.isBeforeShare()

    fun who(
        uid: String?,
        at: Instant?,
    ): Who {
        if (uid == null) return Who.Nobody
        val joined = members[uid]
        val named =
            uid == creator ||
                (joined != null && (at == null || (!at.isBefore(joined) && !at.isBeforeShare())))
        return when {
            !named -> Who.Nobody
            uid == me -> Who.Me
            else -> Who.Member(uid)
        }
    }

    private fun Instant.isBeforeShare() = historyFrom != null && isBefore(historyFrom)
}
