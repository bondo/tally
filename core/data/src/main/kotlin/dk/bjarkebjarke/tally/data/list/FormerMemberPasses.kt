package dk.bjarkebjarke.tally.data.list

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * The passes of [FirestoreFormerMembers] that opened lists started, one per list, one holder per session (M2-385). A
 * pass runs in [scope], so it goes on after its list is left, till it is done, the process ends, the list is opened
 * again (the new pass has what the server holds then) or a sign-out calls [clear]. Nothing takes one up again at the
 * app's start; the next open does. Passes of different lists run side by side.
 */
internal class FormerMemberPasses(
    private val scope: CoroutineScope,
) {
    private val running = mutableMapOf<String, Job>()

    /**
     * Runs [pass] on [listId] and cancels the one that still runs there, waiting for its end. A page that one had on
     * its way is still sent; should it be denied, its items are left to the next open.
     */
    fun start(
        listId: String,
        pass: suspend () -> Unit,
    ) {
        synchronized(running) {
            val old = running[listId]
            old?.cancel() // here, as the new one may be cancelled before it begins
            val job =
                scope.launch {
                    old?.join()
                    pass()
                }
            running[listId] = job
            job.invokeOnCompletion { synchronized(running) { if (running[listId] === job) running -= listId } }
        }
    }

    /** Ends them all, for a sign-out: a call of theirs on the instance it terminated may never answer. */
    fun clear() =
        synchronized(running) {
            running.values.toList().forEach { it.cancel() }
            running.clear()
        }
}
