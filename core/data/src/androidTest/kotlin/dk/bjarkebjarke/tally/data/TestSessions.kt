package dk.bjarkebjarke.tally.data

import android.util.Log
import com.google.firebase.FirebaseApp
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.list.QueuedRecord
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job

/**
 * The sessions one test makes on the shared apps (M2-391, #1772). The app has one session per process, whose `clear()`
 * lets nothing open the files before they are deleted; the tests have many on the same files. A leftover of an ended
 * test that asks its session for an instance would open them while a later test's clear deletes them. So [retire] ends
 * each one: from then on it gets a throwaway app's instance, and the log names who asked.
 */
internal class TestSessions {
    private val made = mutableListOf<Made>()

    /** A session on [app]'s Firestore on the emulator, with its own settling scope, which [retire] ends. */
    fun session(
        app: FirebaseApp,
        queued: QueuedRecord? = null,
    ): FirestoreSession {
        val settling = CoroutineScope(SupervisorJob())
        val ended = Ended()
        val session =
            FirestoreSession(settling, queued) {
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
     * Clears each session, which also drops the instance it holds, and then ends its settling scope. One after the
     * other: each is retired before the next one's clear runs.
     */
    suspend fun retire() {
        val ending = made.toList()
        made.clear()
        for (one in ending) {
            one.session.clear()
            one.ended.value = true
            one.settling.coroutineContext.job
                .cancelAndJoin()
        }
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
