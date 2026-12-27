package dk.bjarkebjarke.tally.data.list

import com.google.firebase.firestore.DocumentSnapshot
import dk.bjarkebjarke.tally.data.household.StillMeant
import dk.bjarkebjarke.tally.data.household.queuedSent
import dk.bjarkebjarke.tally.data.household.sendIfStillMeant
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.data.shape.ListPayloads
import dk.bjarkebjarke.tally.data.shape.toFirestore
import dk.bjarkebjarke.tally.domain.household.CurrentMembership
import dk.bjarkebjarke.tally.domain.list.ListSharing
import dk.bjarkebjarke.tally.domain.list.TallyList
import kotlinx.coroutines.flow.first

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
     * nothing changed. A share is only of the list as it was in its transaction: one that hangs on its way does not
     * undo a stop sharing made on another device meanwhile. A stop sharing reads nothing, as every change of a member
     * would refuse it: one that hangs can still make a list private that was shared again within about a minute.
     */
    suspend fun shared(
        session: FirestoreSession,
        membership: CurrentMembership,
        read: DocumentSnapshot,
        uid: String,
        share: Boolean,
    ): ListSharing {
        val own = ListDocs.toList(read)?.takeIf { it.mayChange(uid, share) }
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
                val asRead =
                    StillMeant(if (share) listOf(list.path) else emptyList()) { docs ->
                        docs.all { ListDocs.toList(it)?.mayChange(uid, share) == true }
                    }
                sendIfStillMeant(list.firestore, asRead) {
                    it.update(list, ListPayloads.sharedWith(to).toFirestore())
                }
                ListSharing.Done
            }
        }
    }

    /** Whether [uid] may [share] this list, or stop sharing it: their own, not being deleted, and not so already. */
    private fun TallyList.mayChange(
        uid: String,
        share: Boolean,
    ) = createdBy == uid && !deleting && (sharedWith == null) == share
}
