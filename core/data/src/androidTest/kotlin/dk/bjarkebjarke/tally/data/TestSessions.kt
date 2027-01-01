package dk.bjarkebjarke.tally.data

import android.util.Log
import com.google.firebase.FirebaseApp
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.list.HistoryBudget
import dk.bjarkebjarke.tally.domain.list.QueuedRecord
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.tasks.await

/**
 * The sessions one test makes on the shared apps (M2-391, #1772). The app has one session per process, whose `clear()`
 * lets nothing open the files before they are deleted; the tests have many on the same files. A leftover of an ended
 * test that asks its session for an instance would open them while a later test's clear deletes them. So [retire] ends
 * each one: from then on it gets a throwaway app's instance, and the log names who asked.
 */
internal class TestSessions {
    private val made = mutableListOf<Made>()

    /** What the phone has left, in bytes, as each session reads it before a change (M2-372): enough, by default. */
    var freeSpace: () -> Long = { Long.MAX_VALUE }

    /** A session on [app]'s Firestore on the emulator, with its own settling scope, which [retire] ends. */
    fun session(
        app: FirebaseApp,
        queued: QueuedRecord? = null,
        budget: HistoryBudget = HistoryBudget(),
    ): FirestoreSession {
        val settling = CoroutineScope(SupervisorJob())
        val ended = Ended()
        val session =
            FirestoreSession(settling, queued, { freeSpace() }, budget) {
                if (ended.value) {
                    Log.w(TAG, "a retired test session of ${app.name} asked for Firestore", Throwable())
                    FirebaseEmulator.retiredFirestore(app)
                } else {
                    FirebaseEmulator.firestore(app)
                }
            }
        made += Made(session, settling, ended)
        return session
    }

    /**
     * Clears each session, which also drops the instance it holds, and then ends its settling scope. Before the first
     * clear every session holds an instance and is retired: so from the first delete of files on, a session answers
     * what it holds or a throwaway, never a new instance on the shared files, also between its drop and the end of its
     * clear. All are terminated before the first delete, as a session can hold an older instance of an app whose files
     * another one's still has open.
     */
    suspend fun retire() {
        val held = made.map { it.session.firestore() }
        made.forEach { it.ended.value = true }
        held.forEach { it.terminate().await() }
        for (one in made) {
            if (!one.session.clear()) Log.w(TAG, "a test session's clear failed")
            one.settling.coroutineContext.job
                .cancelAndJoin()
        }
        made.clear()
    }

    private class Ended {
        @Volatile var value = false
    }

    private class Made(
        val session: FirestoreSession,
        val settling: CoroutineScope,
        val ended: Ended,
    )

    private companion object {
        const val TAG = "TestSessions"
    }
}
