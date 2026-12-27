package dk.bjarkebjarke.tally.data.list

import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldPath
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.household.StillMeant
import dk.bjarkebjarke.tally.data.household.queuedSent
import dk.bjarkebjarke.tally.data.household.sendIfStillMeant
import dk.bjarkebjarke.tally.data.household.started
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.data.shape.ListPayloads
import dk.bjarkebjarke.tally.data.shape.toFirestore
import dk.bjarkebjarke.tally.domain.household.CurrentMembership
import dk.bjarkebjarke.tally.domain.list.ListSharing
import dk.bjarkebjarke.tally.domain.list.TallyList
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.tasks.await

/** The writes of [FirestoreLists] that follow its gate checks (M2-21, M2-80). */
internal object ListWrites {
    /** M2-80: the caller's own list that is not being deleted but has a newer schemaVersion; nothing is written. */
    fun readOnly(
        list: TallyList,
        uid: String,
    ): Boolean = list.createdBy == uid && !list.deleting && !list.editable

    /**
     * The share or stop-sharing write of [uid]'s own list, as the server holds it in [read]; what the phone has queued
     * is sent first. Never queued itself (M2-333): one attempt, as the Leave's writes ([sendIfStillMeant]), so one that
     * loses the connection throws, and does not land once the connection is back, when the screen has long said that
     * nothing changed. A share is only of the list as in [read] ([asIn]), so one that hangs undoes no stop sharing made
     * on another device meanwhile. A stop sharing reads nothing, as every change of a member would refuse it: one that
     * hangs can still make a list private that was shared again within about a minute.
     */
    suspend fun shared(
        session: FirestoreSession,
        membership: CurrentMembership,
        read: DocumentSnapshot,
        uid: String,
        share: Boolean,
    ): ListSharing {
        val own =
            ListDocs.toList(read)?.takeIf { it.createdBy == uid && !it.deleting && (it.sharedWith == null) == share }
        val to = if (share) membership.current().first()?.householdId else null
        return when {
            own == null -> {
                ListSharing.Failed
            }

            to == null && share -> {
                ListSharing.NoHousehold
            }

            !session.queuedSent() -> {
                ListSharing.Failed
            }

            else -> {
                val list = read.reference
                val meant = if (share) asIn(read) else StillMeant(emptyList()) { true }
                sendIfStillMeant(list.firestore, meant) {
                    it.update(list, ListPayloads.sharedWith(to).toFirestore())
                }
                ListSharing.Done
            }
        }
    }

    /**
     * The private list [read] did not change since: every change moves its `updatedAt`. When a change of this phone was
     * unsent in [read], that time was not known, and the list only has to be private and not being deleted still.
     */
    private fun asIn(read: DocumentSnapshot): StillMeant {
        val written = ListDocs.written(read)
        return StillMeant(listOf(read.reference.path)) { (now) ->
            val list = ListDocs.toList(now)
            val same = written == null || ListDocs.written(now) == written
            list != null && list.sharedWith == null && !list.deleting && same
        }
    }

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
