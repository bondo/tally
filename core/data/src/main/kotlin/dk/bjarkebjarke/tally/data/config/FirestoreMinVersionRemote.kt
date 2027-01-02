package dk.bjarkebjarke.tally.data.config

import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.data.session.NoRoomException
import dk.bjarkebjarke.tally.data.session.roomToListen
import dk.bjarkebjarke.tally.domain.config.MinVersionRemote
import dk.bjarkebjarke.tally.domain.session.readAgainIfCut
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.tasks.await

/**
 * M1-82: `config/app.minVersionCode` with one `get()`, allowed signed out by the rules (START-01). A missing document
 * or field is a success of `null`; anything else that goes wrong is a failed [Result], never a throw. A clear of the
 * session (the signed-out cleanup at a signed-out start, or Firebase's own sign-out at a warm return) can terminate the
 * instance under the read: it then reads once more on the new instance (#407, [readAgainIfCut]) within the update
 * gate's time limit. On a full phone nothing is read, as Firestore stores what it reads: it fails as offline, so the
 * last minimum read holds till a return with room (M2-372.3.1).
 */
class FirestoreMinVersionRemote(
    private val session: FirestoreSession,
) : MinVersionRemote {
    override suspend fun fetch(): Result<Long?> =
        if (session.roomToListen()) {
            readAgainIfCut(session::firestore, session::holds, CUT_CHECK_MS, ::read)
        } else {
            Result.failure(NoRoomException())
        }

    private suspend fun read(instance: FirebaseFirestore): Result<Long?> {
        val get =
            try {
                instance.document(CONFIG_PATH).get()
            } catch (expected: IllegalStateException) {
                // Terminated: a clear runs on it. Like a get() in flight when it is terminated, this never answers, and
                // readAgainIfCut reads on the new instance once the clear has ended.
                awaitCancellation()
            }
        return try {
            when (val value = get.await().get(FIELD)) {
                null -> Result.success(null)
                is Long -> Result.success(value)
                else -> Result.failure(IllegalStateException("$FIELD is not a whole number"))
            }
        } catch (expected: CancellationException) {
            throw expected
        } catch (expected: FirebaseFirestoreException) {
            Result.failure(expected)
        } catch (expected: IllegalStateException) {
            Result.failure(expected)
        }
    }

    private companion object {
        const val CONFIG_PATH = "config/app"
        const val FIELD = "minVersionCode"

        /** How often a read looks whether a clear has ended on its instance: well inside the gate's 5 s. */
        const val CUT_CHECK_MS = 500L
    }
}
