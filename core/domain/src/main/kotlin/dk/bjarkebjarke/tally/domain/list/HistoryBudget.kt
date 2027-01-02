package dk.bjarkebjarke.tally.domain.list

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** The entries of lists' histories that this phone deleted on [day], a day of Firestore's limits. */
data class DeletedEntries(
    val day: LocalDate,
    val count: Int,
)

/** Where the phone keeps the last [DeletedEntries], also over a restart and a sign-out: the limits are everyone's. */
interface DeletedEntriesStore {
    /** Null when there is none, or it cannot be read. */
    suspend fun read(): DeletedEntries?

    /** One that cannot be saved is lost with the process. */
    suspend fun save(deleted: DeletedEntries)
}

/**
 * How many entries of deleted lists' histories this phone may still delete today (M3.md H16; PLAN 3.3), as the 20,000
 * deletes a day are everyone's. All lists share it, and one phone has one. Kept in [store], if any; [now] is the
 * phone's clock. A page has [answerIn] to be answered: the SDK never says that a limit is used up, it keeps trying.
 */
class HistoryBudget(
    private val store: DeletedEntriesStore? = null,
    val answerIn: Duration = Duration.ofSeconds(ANSWER_SECONDS),
    private val now: () -> Instant = Instant::now,
) {
    private val turn = Mutex()
    private var known: DeletedEntries? = null

    /**
     * How many of a page's [entries] may be deleted now, of [limit] a day; they count from here on, so a page that a
     * process did not get to send counts too. Null when the page must wait for a later day: nothing is left for its
     * entries, or the day is [over].
     */
    suspend fun take(
        entries: Int,
        limit: Int,
    ): Int? =
        turn.withLock {
            val day = dayOf(now())
            val used = used(day)
            val granted = minOf(entries, limit - used)
            when {
                used == OVER || (granted <= 0 && entries > 0) -> null
                else -> granted.coerceAtLeast(0).also { if (it > 0) note(day, used + it) }
            }
        }

    /**
     * No page more today, of any limit: one was not answered in [answerIn]. When the day changed meanwhile, that is the
     * new day, as nothing more is to be queued behind that page (H16): the rest then goes a day later.
     */
    suspend fun end() = turn.withLock { note(dayOf(now()), OVER) }

    /** Whether [end] was called today. */
    suspend fun over(): Boolean = turn.withLock { used(dayOf(now())) == OVER }

    /** What [day] has used. A count of any other day is over, also of a later one, which a wrong clock can leave. */
    private suspend fun used(day: LocalDate): Int {
        val last = known ?: store?.read().also { known = it }
        return last?.takeIf { it.day == day }?.count ?: 0
    }

    private suspend fun note(
        day: LocalDate,
        count: Int,
    ) {
        val deleted = DeletedEntries(day, count)
        known = deleted
        store?.save(deleted)
    }

    companion object {
        /** Entries a day from one phone. */
        const val A_DAY = 2_000

        /** Entries a day from one phone while it deletes an account, all others it deleted that day included. */
        const val WITH_ACCOUNT = 5_000

        /**
         * Of another person's deleted list while the phone deletes an account (M3-13): none, as they would be taken
         * from the own lists, which the account waits for. Who still sees that list deletes them.
         */
        const val OF_ANOTHER = 0

        private const val OVER = Int.MAX_VALUE
        private const val ANSWER_SECONDS = 30L

        /** The free tier's limits start again around midnight Pacific time (PLAN 3.3). */
        private val PACIFIC = ZoneId.of("America/Los_Angeles")

        /** The day of Firestore's limits that [time] is on. */
        fun dayOf(time: Instant): LocalDate = time.atZone(PACIFIC).toLocalDate()
    }
}
