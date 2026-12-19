package dk.bjarkebjarke.tally.data.list

import com.google.android.gms.tasks.Task
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import dk.bjarkebjarke.tally.data.household.started
import dk.bjarkebjarke.tally.data.shape.ListPayloads
import dk.bjarkebjarke.tally.data.shape.toFirestore
import dk.bjarkebjarke.tally.domain.household.CurrentMembership
import dk.bjarkebjarke.tally.domain.list.ListDeletion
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

    /** The share or stop-sharing write of [read], awaited; [list] is how the server holds it. */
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
            started {
                read.reference.update(ListPayloads.sharedWith(to).toFirestore())
            }.await()
            ListSharing.Done
        }
    }

    /** Update list shape 4 queued, then [ListDeletePass]; Failed for no list or the instance a sign-out terminated. */
    suspend fun flagged(
        document: DocumentReference?,
        afterStep: suspend (PassStep) -> Unit,
    ): ListDeletion {
        val flag = document?.let(::flag)
        if (document == null || flag == null) return ListDeletion.Failed
        afterStep(PassStep.FLAG)
        return ListDeletePass(document, afterStep).run { flag.await() }
    }

    /** Update list shape 4, queued: `deleting` and `updatedAt`; null on the instance a sign-out terminated. */
    private fun flag(document: DocumentReference): Task<*>? =
        try {
            // not a suspend function, so the IllegalStateException is never a CancellationException
            document.update(ListPayloads.deleting().toFirestore())
        } catch (expected: IllegalStateException) {
            null
        }
}
