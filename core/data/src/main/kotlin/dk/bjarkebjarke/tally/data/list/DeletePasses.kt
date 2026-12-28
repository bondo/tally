package dk.bjarkebjarke.tally.data.list

import kotlinx.coroutines.CompletableJob
import kotlinx.coroutines.Job

/**
 * The turns of the [ListDeletePass]es on one Firestore instance (M3-12.1.1): a delete, the resume when the app comes to
 * the front and an account deletion can each start one on the same list. A read from the server leaves out what this
 * phone deletes and has no answer for yet, so a second pass beside the first could take a list for empty, or a log of
 * its history, that is not. So one waits for the other's end, and then reads for itself.
 */
internal class DeletePasses {
    /** A pass's turn; it lasts till [sent], the last thing it sent, is answered, also when the pass is cancelled. */
    class Turn {
        var sent: Job? = null
    }

    private val running = mutableMapOf<String, CompletableJob>()
    private var cleared = false

    /** Runs [pass] on [listId] once no other has its turn there; those of different lists run side by side. */
    suspend fun <T> alone(
        listId: String,
        pass: suspend (Turn) -> T,
    ): T {
        val over = Job()
        while (true) (synchronized(running) { ahead(listId, over) } ?: break).join()
        val turn = Turn()
        return try {
            pass(turn)
        } finally {
            turn.sent?.invokeOnCompletion { end(listId, over) } ?: end(listId, over)
        }
    }

    /** The turn to wait for, or null once [over] stands for this one's; after [clear] there are none. */
    private fun ahead(
        listId: String,
        over: CompletableJob,
    ): Job? = if (cleared) null else running.putIfAbsent(listId, over)

    private fun end(
        listId: String,
        over: CompletableJob,
    ) {
        synchronized(running) { running.remove(listId, over) }
        over.complete()
    }

    /**
     * For a sign-out: none waits for another from now on, as a call on the instance it terminated may never answer. A
     * pass that waited goes on and finds that out itself. The next instance has a holder of its own.
     */
    fun clear() {
        val turns =
            synchronized(running) {
                cleared = true
                running.values.toList().also { running.clear() }
            }
        turns.forEach { it.complete() }
    }
}
