package dk.bjarkebjarke.tally.data.session

import com.google.android.gms.tasks.Task
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Transaction
import com.google.firebase.firestore.TransactionOptions
import java.util.WeakHashMap

/**
 * The app's only way to `runTransaction` (M2-405.1; NoBareTransactionTest). The library (27.3.0) runs [body] on one
 * pool of 5 threads for the whole process, and a read in it waits with no limit for an answer that a terminated
 * instance drops: its thread would stay taken till the process ends, and with all 5 taken no transaction starts again.
 * One sign-out can take them all, as each refused item change is read back in a transaction of its own. So
 * [FirestoreSession.clear] ends them with [endTransactions].
 */
internal fun <T> FirebaseFirestore.transaction(
    options: TransactionOptions = TransactionOptions.Builder().build(),
    body: (Transaction) -> T,
): Task<T> = runTransaction(options) { transaction -> transactions.run(this) { body(transaction) } }

/**
 * Frees the threads of this instance's transactions. Only once it is terminated: it then tells nobody how one ended, as
 * before, so a caller still needs its time limit. Before that, the caller would get the interruption as a failure that
 * is not Firestore's. Nothing waits for the reads instead: one on a connection that hangs takes up to a minute, and
 * a sign-out must not.
 */
internal fun FirebaseFirestore.endTransactions() = transactions.end(this)

private val transactions = EndableCalls<FirebaseFirestore>()

/** Calls that block their thread, each of an owner, till [end] interrupts those of one owner and refuses new ones. */
internal class EndableCalls<K : Any> {
    private class Calls {
        val threads = mutableSetOf<Thread>()
        var ended = false
    }

    private val owners = WeakHashMap<K, Calls>()

    /** What [call] answers; throws without calling it when [owner] has ended, as a later attempt or one that waited. */
    fun <T> run(
        owner: K,
        call: () -> T,
    ): T {
        val thread = Thread.currentThread()
        synchronized(owners) {
            val calls = of(owner)
            check(!calls.ended) { "terminated" }
            calls.threads += thread
        }
        try {
            return call()
        } finally {
            synchronized(owners) {
                val calls = of(owner)
                calls.threads -= thread
                if (calls.ended) Thread.interrupted() // one that came too late is not for the thread's next work
            }
        }
    }

    fun end(owner: K) =
        synchronized(owners) {
            val calls = of(owner)
            calls.ended = true
            calls.threads.forEach(Thread::interrupt)
        }

    private fun of(owner: K) = owners.getOrPut(owner, ::Calls)
}
