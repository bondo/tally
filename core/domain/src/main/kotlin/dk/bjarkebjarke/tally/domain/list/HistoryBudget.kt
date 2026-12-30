package dk.bjarkebjarke.tally.domain.list

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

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

/** The count of M3-12.1.2.1, not kept yet: every page may go. */
class HistoryBudget(
    private val store: DeletedEntriesStore? = null,
    val answerIn: Duration = Duration.ZERO,
    private val now: () -> Instant = Instant::now,
) {
    suspend fun take(
        entries: Int,
        limit: Int,
    ): Int? = entries.takeIf { store?.read()?.count != limit }

    suspend fun end() {
        store?.save(DeletedEntries(now().atOffset(ZoneOffset.UTC).toLocalDate(), 0))
    }

    suspend fun over(): Boolean = store?.read()?.count == Int.MAX_VALUE

    companion object {
        const val A_DAY = 2_000
        const val WITH_ACCOUNT = 5_000
    }
}
