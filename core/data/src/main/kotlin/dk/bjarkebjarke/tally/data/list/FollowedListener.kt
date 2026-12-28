package dk.bjarkebjarke.tally.data.list

import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code
import com.google.firebase.firestore.ListenSource
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.data.session.leftWithRoom
import dk.bjarkebjarke.tally.data.session.listening
import dk.bjarkebjarke.tally.data.session.readOnce
import dk.bjarkebjarke.tally.data.session.reportedSnapshots
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.retryWhen

/**
 * The listener of [what] on the server, again after a denial while [local] had a write unsent since it began; until
 * the queued writes are sent it shows the phone's own copy (#790 R2-04), and so till a denied create of the list is
 * answered for good (M2-128.4.2). [report] gets each `hasPendingWrites`.
 *
 * The open list's other listeners stay registered meanwhile (M2-176, #1264): the Firestore client (27.2.0) does not
 * count the denial of a listen removed before it came as its answer, takes the server's snapshot for that answer
 * when the query is listened to again, and drops it, so the list stays empty. So [UnansweredListens] keeps the
 * listener a collector leaves till its answer (M2-176.1). A denial that may answer such a listen from before this
 * one says nothing of the list now: the listener asks again.
 *
 * On a full phone it shows what the phone's copy holds until there is room for a listener ([listening]).
 */
internal fun <S : Any> FirestoreSession.followed(
    key: String,
    what: Followed<S>,
    local: UnsentSince,
    report: (Boolean) -> Unit = {},
): Flow<S> =
    flow {
        var mark = 0
        var joined = false
        val listener =
            reportedSnapshots(key, what.metadata, report) {
                report(false) // a new listener of the list doc tells by its first snapshot, at once
                mark = local.mark()
                joined = unanswered.on(key)
                unanswered.register(key, { snap -> what.metadata(snap).isFromCache }, it) { answer ->
                    what.register(ListenSource.DEFAULT, answer)
                }
            }
        val once = reportedSnapshots(key, what.metadata, report) { readOnce(what.read, it) }
        val server = listening(once, listener) { unanswered.mustWait(key) }
        val copy =
            reportedSnapshots(key, what.metadata, report) {
                what.register(ListenSource.CACHE, it).leftWithRoom(this@followed)
            }
        emitAll(
            server.retryWhen { cause, _ ->
                when {
                    cause !is FirebaseFirestoreException -> false
                    joined && cause.code == Code.PERMISSION_DENIED -> true
                    local.since(mark) -> emitUntil(copy, ::awaitPendingWrites)
                    else -> emitTillCreated(local.listId, deniedLists.creates, copy)
                }
            },
        )
    }
