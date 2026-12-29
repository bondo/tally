package dk.bjarkebjarke.tally.data

import com.google.firebase.firestore.core.Transaction
import java.util.concurrent.ThreadPoolExecutor
import com.google.firebase.firestore.Transaction as ReadingTransaction

/** The library's one pool (27.3.0), on which the transaction functions of all instances of the process run. */
internal fun transactionPool() = Transaction.getDefaultExecutor() as ThreadPoolExecutor

/**
 * Interrupts each thread that is inside a transaction's read, which ends the read and frees the thread (M2-405). One
 * whose instance was terminated meanwhile waits for good otherwise, also a later attempt of the same transaction. Only
 * for a moment when no instance that reads is still wanted: between two tests.
 */
internal fun endTransactionReads() =
    Thread
        .getAllStackTraces()
        .filterValues { stack -> stack.any { it.className == ReadingTransaction::class.java.name } }
        .keys
        .forEach(Thread::interrupt)
