package dk.bjarkebjarke.tally.data.list

import com.google.firebase.firestore.DocumentSnapshot
import dk.bjarkebjarke.tally.data.household.started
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
     * The share or stop-sharing write of [read], awaited; [list] is how the server holds it. A share of a list with a
     * history hides what is older from the others ([ListPayloads.sharedFromNow], M3-12); without one it is as before.
     * When another phone starts the history after [read], the rules refuse the share, and the next try has it.
     */
    suspend fun shared(
        membership: CurrentMembership,
        read: DocumentSnapshot,
        list: TallyList?,
        uid: String,
        share: Boolean,
    ): ListSharing {
        val own = list?.takeIf { it.createdBy == uid && !it.deleting && (it.sharedWith == null) == share }
        val to = if (share) membership.current().first()?.householdId else null
        return if (own == null || (to == null && share)) {
            own?.let { ListSharing.NoHousehold } ?: ListSharing.Failed
        } else {
            val hides = to != null && read.contains(HISTORY_FROM)
            val change = if (hides) ListPayloads.sharedFromNow(to) else ListPayloads.sharedWith(to)
            started { read.reference.update(change.toFirestore()) }.await()
            ListSharing.Done
        }
    }

    /** The list's key that says it has a history, from when on the others read it (M3.md H13). */
    private const val HISTORY_FROM = "historyFrom"
}
