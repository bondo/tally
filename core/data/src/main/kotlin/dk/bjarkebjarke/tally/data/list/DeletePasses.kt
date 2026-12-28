package dk.bjarkebjarke.tally.data.list

import kotlinx.coroutines.CompletableJob
import kotlinx.coroutines.Job

/**
 * The turns of the [ListDeletePass]es on one Firestore instance, one holder per session (M3-12.1.1): a delete, the
 * resume when the app comes to the front and an account deletion can each start one on the same list. A read from the
 * server leaves out what this phone deletes and has no answer for yet, so a second pass beside the first could take a
 * list for empty, or a log of its history, that is not. So one waits for the other's end, and then reads for itself.
 */
internal class DeletePasses {
    private val running = mutableMapOf<String, CompletableJob>()

    /** Runs [pass] on [listId] once no other runs there; those of different lists run side by side. */
    suspend fun <T> alone(
        listId: String,
        pass: suspend () -> T,
    ): T {
        val turn = Job()
        while (true) (synchronized(running) { running.putIfAbsent(listId, turn) } ?: break).join()
        return try {
            pass()
        } finally {
            synchronized(running) { running.remove(listId, turn) }
            turn.complete()
        }
    }

    /**
     * Ends every turn, for a sign-out: a call on the instance it terminated may never answer, and a pass that waited
     * finds out at its first call there. So a turn never outlives its instance.
     */
    fun clear() =
        synchronized(running) {
            running.values.forEach { it.complete() }
            running.clear()
        }
}
