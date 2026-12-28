package dk.bjarkebjarke.tally.data.list

import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldPath
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.household.HOUSEHOLD_ID
import dk.bjarkebjarke.tally.data.household.QUEUED_MS
import dk.bjarkebjarke.tally.data.household.StillMeant
import dk.bjarkebjarke.tally.data.household.queuedSent
import dk.bjarkebjarke.tally.data.household.sendIfStillMeant
import dk.bjarkebjarke.tally.data.household.started
import dk.bjarkebjarke.tally.data.household.stringOrNull
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.data.shape.ListPayloads
import dk.bjarkebjarke.tally.data.shape.toFirestore
import dk.bjarkebjarke.tally.domain.household.CurrentMembership
import dk.bjarkebjarke.tally.domain.list.ListSharing
import dk.bjarkebjarke.tally.domain.list.TallyList
import dk.bjarkebjarke.tally.domain.list.isAsAsked
import dk.bjarkebjarke.tally.domain.list.shareStands
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull

/** The writes of [FirestoreLists] that follow its gate checks (M2-21, M2-80). */
internal object ListWrites {
    /** M2-80: the caller's own list that is not being deleted but has a newer schemaVersion; nothing is written. */
    fun readOnly(
        list: TallyList,
        uid: String,
    ): Boolean = list.createdBy == uid && !list.deleting && !list.editable

    /**
     * [uid]'s list [listId] read again into the phone's copy, which a transaction skips. By a query the app has no
     * listener on: those of the open list would answer a read of the document, and can lag (M2-299).
     */
    suspend fun cached(
        session: FirestoreSession,
        uid: String,
        listId: String,
    ) {
        try {
            started {
                session
                    .firestore()
                    .collection("lists")
                    .whereEqualTo("createdBy", uid)
                    .whereEqualTo(FieldPath.documentId(), listId)
                    .get(Source.SERVER)
            }.await()
        } catch (expected: FirebaseFirestoreException) {
            // written; the listeners bring the copy up to date once the server answers
        }
    }
}

/**
 * The [share] or stop sharing of [uid]'s own list, as [shown]: the read at the confirm, which the open list's listener
 * answers, and that can lag (M2-299). Never queued (M2-333): one attempt, as the Leave's writes ([sendIfStillMeant]),
 * so one that loses the connection does not land once it is back, when the screen has long said that nothing changed.
 * What the phone has queued is sent first, and nothing is written when that takes too long ([queuedSent]).
 *
 * A share goes by the list as its own transaction reads it, past the listener, and the server refuses it when the list
 * changed after that read. An answer that took longer than [IN_TIME_MS] by the phone's clock [now] only counts for a
 * list that is still as [shown] ([shareStands]), so a share that hangs undoes no stop sharing made on another device
 * meanwhile, but for one in those seconds or while the queue was sent. A share so refused is not sent once more, also
 * when a change of this phone, such as an add, did it: had another device shared the list and stopped sharing it before
 * that add, the server's list would look the same.
 * A stop sharing reads nothing, as every change of a member would refuse it: one that hangs can still make a list
 * private that was shared again within about a minute, and one of a list that is private already moves its time.
 *
 * One that failed, or a stop of a list shown as private, is done when the server's list [isAsAsked] (M2-335).
 */
internal class SharingChange(
    private val session: FirestoreSession,
    private val uid: String,
    private val shown: DocumentSnapshot,
    private val share: Boolean,
    private val now: () -> Long,
) {
    private val list = shown.reference

    suspend fun run(membership: CurrentMembership): ListSharing {
        val own = ListDocs.toList(shown)?.takeIf { it.createdBy == uid && !it.deleting }
        val to = if (share) membership.current().first()?.householdId else null
        return when {
            own == null -> ListSharing.Failed
            share && to == null -> if (own.sharedWith == null) ListSharing.NoHousehold else ListSharing.Failed
            !session.queuedSent() -> ListSharing.Failed
            !share && own.sharedWith == null && asAsked() -> ListSharing.Done
            sent(to) || asAsked() -> ListSharing.Done
            else -> ListSharing.Failed
        }
    }

    private suspend fun sent(to: String?): Boolean =
        try {
            if (to == null) {
                val stop = ListPayloads.sharedWith(null)
                val always = StillMeant(emptyList()) { true }
                sendIfStillMeant(list.firestore, always) { it.update(list, stop.toFirestore()) }
            } else {
                shareWith(to)
            }
            true
        } catch (expected: FirebaseFirestoreException) {
            false // cut off, denied, no longer meant, or the instance a sign-out terminated
        }

    /**
     * A share of a list with a history hides what is older from the others ([ListPayloads.sharedFromNow], M3-12), also
     * when that history began after the list was [shown].
     */
    private suspend fun shareWith(householdId: String) {
        val asked = now()
        var hides = false
        val meant =
            StillMeant(listOf(list.path)) { (read) ->
                hides = read.contains(HISTORY_FROM)
                shareStands(ListDocs.written(shown), ListDocs.toList(read), inTime = now() - asked <= IN_TIME_MS)
            }
        sendIfStillMeant(list.firestore, meant) {
            val change = if (hides) ListPayloads.sharedFromNow(householdId) else ListPayloads.sharedWith(householdId)
            it.update(list, change.toFirestore())
        }
    }

    /** Whether the server has the list as asked ([isAsAsked]); false when it does not answer in time. */
    private suspend fun asAsked(): Boolean {
        var found = false
        val paths = listOfNotNull(list.path, "users/$uid".takeIf { share })
        val look =
            StillMeant(paths) { docs ->
                val householdId = if (share) docs.last().stringOrNull(HOUSEHOLD_ID) else null
                found = isAsAsked(ListDocs.toList(docs.first()), uid, share, householdId)
                false // there is nothing to write, and a transaction that ends well asks the server once more
            }
        try {
            withTimeoutOrNull(paths.size * IN_TIME_MS) { sendIfStillMeant(list.firestore, look) {} }
        } catch (expected: FirebaseFirestoreException) {
            return found
        }
        return false
    }

    internal companion object {
        /** For each read. */
        const val IN_TIME_MS = QUEUED_MS

        /** The list's key that says it has a history, from when on the others read it (M3.md H13). */
        private const val HISTORY_FROM = "historyFrom"
    }
}
