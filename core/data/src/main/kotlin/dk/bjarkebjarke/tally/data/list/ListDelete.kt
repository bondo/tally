package dk.bjarkebjarke.tally.data.list

import com.google.android.gms.tasks.Task
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.data.shape.ListPayloads
import dk.bjarkebjarke.tally.data.shape.toFirestore
import dk.bjarkebjarke.tally.domain.list.AfterDenial
import dk.bjarkebjarke.tally.domain.list.CountedWrites
import dk.bjarkebjarke.tally.domain.list.DeniedWrite
import dk.bjarkebjarke.tally.domain.list.ItemDenial
import dk.bjarkebjarke.tally.domain.list.ListDeletion
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.tasks.await

/**
 * [uid]'s delete of [list] (M2.md L4): update list shape 4 queued, then [ListDeletePass]. A flag the server refused on
 * a list that is still there is followed as [ListCommits] does a rename (M2-324, SYNC-02.6): sent once more, but not
 * on a list a newer app wrote (LIST-01.8), then told of on the session's denials; neither once a sign-out came between.
 * [after] runs after each [PassStep], and [read] reads the list after a denial (tests).
 */
internal class ListDelete(
    private val list: DocumentReference,
    private val uid: String,
    private val session: FirestoreSession,
    private val auth: FirebaseAuth,
    private val after: suspend (PassStep) -> Unit,
    private val read: () -> Task<DocumentSnapshot> = { list.get(Source.SERVER) },
) {
    /** The delete; until it ended, its list is on [FirestoreSession.deletes] and a sign-out waits for it (M2-323). */
    suspend fun run(): ListDeletion {
        session.deletes.update { it + list.id }
        return try {
            session.awaitedAtSignOut { send(1) }
        } finally {
            session.deletes.update { it - list.id }
        }
    }

    /** [sends]: how often the flag is sent with this one. Failed also on the instance a sign-out terminated. */
    private suspend fun send(sends: Int): ListDeletion {
        val flag = flag() ?: return ListDeletion.Failed
        after(PassStep.FLAG)
        val ended = ListDeletePass(list, after, read).run { flag.await() }
        val refused = ended == ListDeletion.Failed || ended == ListDeletion.ReadOnly
        if (refused) after(PassStep.REFUSED)
        return if (refused && again(ended, sends)) send(sends + 1) else ended
    }

    /** Whether the flag, refused after [sends] sends, is sent again; if it is given up, the user is told. */
    private fun again(
        ended: ListDeletion,
        sends: Int,
    ): Boolean {
        if (!session.current(auth, uid, list.firestore)) return false
        val next = CountedWrites.after(DeniedWrite.Rejected, sends, editable = ended != ListDeletion.ReadOnly)
        if (next == AfterDenial.Show) session.told.tryEmit(ItemDenial(list.id, null, DeniedWrite.Rejected))
        return next == AfterDenial.Resend
    }

    /** Update list shape 4, queued: `deleting` and `updatedAt`; null on the instance a sign-out terminated. */
    private fun flag(): Task<*>? =
        try {
            // not a suspend function, so the IllegalStateException is never a CancellationException
            list.update(ListPayloads.deleting().toFirestore())
        } catch (expected: IllegalStateException) {
            null
        }
}
