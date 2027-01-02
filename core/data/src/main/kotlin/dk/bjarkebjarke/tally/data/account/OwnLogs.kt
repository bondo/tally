package dk.bjarkebjarke.tally.data.account

import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code.NOT_FOUND
import com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.list.PassStep
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.data.session.startedWithRoom
import dk.bjarkebjarke.tally.data.shape.HistoryPayloads
import dk.bjarkebjarke.tally.data.shape.toFirestore
import kotlinx.coroutines.tasks.await

/**
 * The close of the signed-in user's own logs on another person's list when they delete their account (M3.md H9, M3-13):
 * their account id goes from each, in one write, and no entry is copied or deleted. Only once no item of the list holds
 * the id, as an entry has the time of its item's change and would tell whose the log was. The logs are found by the
 * id alone, without a start, so also one from before the share; the rules ask nothing of the list for that or for the
 * close, so it may be flagged, or no longer shared or there. [after] runs before each close ([PassStep.CLOSE]; tests).
 */
internal class OwnLogs(
    private val session: FirestoreSession,
    private val after: suspend (PassStep) -> Unit,
) {
    /**
     * Whether no log of [list] holds [uid] any more. One that my other phone closed first, or that went with the list,
     * is refused: the logs are then looked for again, [PASSES] times in all. Any other failure is false at once.
     */
    suspend fun close(
        list: DocumentReference,
        uid: String,
    ): Boolean {
        var closed = pass(list, uid)
        repeat(PASSES - 1) { if (closed == null) closed = pass(list, uid) }
        return closed == true
    }

    /** One pass: null when a close was refused. */
    private suspend fun pass(
        list: DocumentReference,
        uid: String,
    ): Boolean? =
        try {
            val mine = list.collection("history").whereEqualTo("uid", uid)
            for (log in session.startedWithRoom { mine.get(Source.SERVER) }.await().documents) {
                after(PassStep.CLOSE)
                session.startedWithRoom { log.reference.update(HistoryPayloads.closed().toFirestore()) }.await()
            }
            true
        } catch (e: FirebaseFirestoreException) {
            if (e.code == PERMISSION_DENIED || e.code == NOT_FOUND) null else false
        }

    private companion object {
        const val PASSES = 3
    }
}
