package dk.bjarkebjarke.tally.data.list

import com.google.android.gms.tasks.Task
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.data.session.hasRoom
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
 * With no connection the list is read again once there is one, and a flag whose check is never answered is told of as
 * not saved (M2-371, [readBack]).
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
        val pass = ListDeletePass(list, after, read)
        val failure = flag.failure()
        return when {
            failure == null -> followed(pass.run {}, sends, known = true)
            failure.isDenial() -> refused(pass, sends)
            else -> ListDeletion.Left
        }
    }

    /** The server refused the flag: the list is read again, till answered, and followed; Left after a sign-out. */
    private suspend fun refused(
        pass: ListDeletePass,
        sends: Int,
    ): ListDeletion {
        val check = session.readBack(auth, uid, list.firestore, read) ?: return ListDeletion.Left
        val known = check.answered()
        val ended = if (known) pass.ended(check) ?: pass.run {} else ListDeletion.Failed // null: another phone's flag
        return followed(ended, sends, known)
    }

    /** [ended], or the end of the next send of a refused flag; [known]: the server answered for the list. */
    private suspend fun followed(
        ended: ListDeletion,
        sends: Int,
        known: Boolean,
    ): ListDeletion {
        if (ended != ListDeletion.Failed && ended != ListDeletion.ReadOnly) return ended
        after(PassStep.REFUSED)
        return if (again(sends, known && ended != ListDeletion.ReadOnly)) send(sends + 1) else ended
    }

    /**
     * Whether the flag, refused after [sends] sends, is sent again (if known [editable], and there is room for it on
     * the phone, M2-372); else it is told of.
     */
    private fun again(
        sends: Int,
        editable: Boolean,
    ): Boolean {
        if (!session.current(auth, uid, list.firestore)) return false
        val next = CountedWrites.after(DeniedWrite.Rejected, sends, editable)
        if (next == AfterDenial.Show) session.told.tryEmit(ItemDenial(list.id, null, DeniedWrite.Rejected))
        return next == AfterDenial.Resend && session.hasRoom(list.id, null)
    }

    /** Update list shape 4, queued: `deleting` and `updatedAt`; null on the instance a sign-out terminated. */
    private fun flag(): Task<*>? =
        try {
            // not a suspend function, so the IllegalStateException is never a CancellationException
            list.update(ListPayloads.deleting().toFirestore())
        } catch (expected: IllegalStateException) {
            null
        }

    /** Why this write failed; null once the server holds it. */
    private suspend fun Task<*>.failure(): FirebaseFirestoreException? =
        try {
            await()
            null
        } catch (e: FirebaseFirestoreException) {
            e
        }
}
