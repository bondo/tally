package dk.bjarkebjarke.tally.domain.list

import kotlinx.coroutines.flow.Flow
import java.time.ZoneId

/** How [OpenChangeLog.open] or [OpenChangeLog.older] went (M3.md H19, H20, H22). */
enum class LogAnswer {
    /** The page is read. */
    Read,

    /** Offline: the lines are what the phone holds, so changes may be missing. */
    Gaps,

    /** Offline, and the phone holds nothing of this log. */
    NothingHeld,

    /** A read failed or had no answer: the lines given before stay. */
    Unread,

    /** I can no longer see the list: no lines. */
    ListLost,
}

/** The log of changes of one list, for one time on the screen. */
interface OpenChangeLog {
    /**
     * The lines given, null until a page is given and after [LogAnswer.ListLost]; a log without changes has a
     * [LogText] without rows. Besides [open], which goes back to the
     * first page, and [older], only an unsent change of mine moves them: sent, its line gets its time; refused, it goes
     * (H22).
     */
    val lines: Flow<LogText?>

    /** Reads the first page: when the log opens, at "Try again", and once when back online. */
    suspend fun open(): LogAnswer

    /** "Show older": adds the next page. Offline it changes nothing. */
    suspend fun older(): LogAnswer
}

/** The logs of changes of the lists I can see (LIST-08). */
interface ChangeLogs {
    /** The log of [listId], its days those of [zone]. Nothing is read until [OpenChangeLog.open]. */
    fun open(
        listId: String,
        zone: ZoneId,
    ): OpenChangeLog
}
