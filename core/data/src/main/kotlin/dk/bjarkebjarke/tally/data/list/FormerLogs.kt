package dk.bjarkebjarke.tally.data.list

import com.google.android.gms.tasks.Task
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code.NOT_FOUND
import com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.household.started
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.data.session.startedWithRoom
import dk.bjarkebjarke.tally.data.shape.HistoryPayloads
import dk.bjarkebjarke.tally.data.shape.toFirestore
import dk.bjarkebjarke.tally.domain.list.TallyList
import kotlinx.coroutines.tasks.await

/**
 * The logs in the history of [list] on [db], of which the pass of [FirestoreFormerMembers] closes those of former
 * members after its items (M3.md H9, M3-13.1): their account id goes from each, in one write, and no entry is copied or
 * deleted. Only once the server finds no item that names them, as an entry has the time of its item's change and would
 * tell whose the log was; else the next open does it. Nobody is told of a failure, as the user changed nothing.
 * [before] runs before each read and each close, with the path (the tests' hook).
 */
internal class FormerLogs(
    private val session: FirestoreSession,
    private val auth: FirebaseAuth,
    private val uid: String,
    private val list: TallyList,
    private val db: FirebaseFirestore,
    private val before: suspend (path: String) -> Unit,
) {
    /** The logs by whose they are, the closed ones by null; none when there is no history or the read fails. */
    suspend fun read(): Map<String?, List<DocumentReference>> {
        if (list.historyFrom == null) return emptyMap()
        val path = "lists/${list.id}/history"
        // all of them are from then on, and the rules refuse a query without that start (H10)
        val start = list.createdAt.run { Timestamp(epochSecond, nano) }
        return try {
            call(path) { db.collection(path).whereGreaterThanOrEqualTo("since", start).get(Source.SERVER) }
                .groupBy({ it.getString("uid") }, { it.reference })
        } catch (expected: FirebaseFirestoreException) {
            emptyMap()
        }
    }

    /** Closes [logs], each of the former member it is under; the first failure but a refusal ends it. */
    suspend fun close(logs: Map<String?, List<DocumentReference>>) {
        try {
            for ((writer, theirs) in logs) if (!named(writer)) theirs.forEach { close(it) }
        } catch (expected: FirebaseFirestoreException) {
            // the next open goes on with what is left
        }
    }

    /**
     * Whether the server has an item that names [writer]. First it gets every write this phone queued: the copy, which
     * the queries go by too, shows an item without the id once its page is queued, and that can still be denied.
     */
    private suspend fun named(writer: String?): Boolean {
        started { db.waitForPendingWrites() }.await()
        val path = "lists/${list.id}/items"
        return listOf(CREATED_BY, "updatedBy").any { field ->
            !call(path) {
                db
                    .collection(path)
                    .whereEqualTo(field, writer)
                    .limit(1)
                    .get(Source.SERVER)
            }.isEmpty
        }
    }

    /** Refused when another phone was first, when the writer is back or when [log] went with its list: no harm done. */
    private suspend fun close(log: DocumentReference) {
        try {
            call(log.path) { log.update(HistoryPayloads.closed().toFirestore()) }
        } catch (refused: FirebaseFirestoreException) {
            if (refused.code != PERMISSION_DENIED && refused.code != NOT_FOUND) throw refused
        }
    }

    /** What [start] answers. It fails once [uid] is signed out, and on a full phone, which stores what is read. */
    private suspend fun <T> call(
        path: String,
        start: () -> Task<T>,
    ): T {
        before(path)
        return session
            .startedWithRoom {
                check(session.current(auth, uid, db)) { "signed out" }
                start()
            }.await()
    }
}
