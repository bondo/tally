package dk.bjarkebjarke.tally.data.list

import com.google.android.gms.tasks.Task
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code
import dk.bjarkebjarke.tally.data.household.started
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.data.shape.ListPayloads
import dk.bjarkebjarke.tally.data.shape.toFirestore
import dk.bjarkebjarke.tally.domain.list.AfterDenial
import dk.bjarkebjarke.tally.domain.list.CountedWrites
import dk.bjarkebjarke.tally.domain.list.DeniedWrite
import dk.bjarkebjarke.tally.domain.list.ItemDenial
import dk.bjarkebjarke.tally.domain.list.ListChange
import dk.bjarkebjarke.tally.domain.list.ListChanges
import dk.bjarkebjarke.tally.domain.list.ListSchema
import dk.bjarkebjarke.tally.domain.list.TallyList

/**
 * The new lists and renames of [FirestoreLists] and what follows a denial (M2-128.2, SYNC-02.6), as [ItemCommits] does
 * for items: the list read back, [ListChanges.classify], then a drop, one resend (none on a list read-only for this
 * app, LIST-01.8) or an [ItemDenial] of the list itself on the session's denials ([CountedWrites.after]). Only while
 * the process lives, as there. [classified]: the tests' seam.
 */
internal class ListCommits(
    private val session: FirestoreSession,
    private val auth: FirebaseAuth,
    private val classified: (DeniedWrite) -> Unit,
) {
    private val changes = ListChanges()

    /** [change] of [listId] by [uid], queued and not awaited. */
    fun commit(
        listId: String,
        change: ListChange,
        uid: String,
    ) = queue(Sent(listId, change, uid, changes.note(listId, change.name), 1))

    /** This client deletes [listId]: what is denied of it from before is no longer wanted. */
    fun deleted(listId: String) {
        changes.note(listId, null)
    }

    /** [sent] queued, and its denial followed; nothing on the instance a sign-out terminated ([started]). */
    private fun queue(sent: Sent) {
        val (listId, change) = sent
        val db = session.firestore()
        val kind = change.kind?.name
        started {
            if (kind == null) {
                session.list(listId).update(ListPayloads.listName(change.name).toFirestore())
            } else {
                val new = ListPayloads.list(kind, change.name, sent.uid, ListSchema.KNOWN_VERSION)
                session.list(listId).set(new.toFirestore())
            }
        }.addOnCompleteListener { done ->
            val denied = done.exception.isDenial()
            if (kind != null) changes.createAnswered(listId, denied)
            if (denied) denied(sent, db)
        }
    }

    /**
     * [sent], denied: classified on the list as the server holds it, and followed. Nothing when another user signed in,
     * a sign-out came between, or the read fails for another reason than a denial (no connection).
     */
    private fun denied(
        sent: Sent,
        db: FirebaseFirestore,
    ) {
        started { serverList(db, sent.listId) }.addOnCompleteListener { read ->
            val known = read.isSuccessful || read.exception.isDenial()
            if (known && auth.currentUser?.uid == sent.uid && session.holds(db)) {
                val server = if (read.isSuccessful) read.result else null
                if (server != null) changes.createAnswered(sent.listId, denied = false)
                val kind = changes.classify(sent.listId, sent.number, sent.change, server?.name)
                val again = changes.again(sent.listId, sent.change)
                when (CountedWrites.after(kind, sent.sends, server?.editable != false)) {
                    AfterDenial.Drop -> Unit
                    AfterDenial.Show -> session.told.tryEmit(ItemDenial(sent.listId, null, kind))
                    AfterDenial.Resend -> queue(sent.copy(change = again, sends = sent.sends + 1))
                }
                classified(kind)
            }
        }
    }

    /** [listId] on the server, without a write pending here (a transaction); null: not there or being deleted. */
    private fun serverList(
        db: FirebaseFirestore,
        listId: String,
    ): Task<TallyList?> =
        db.runTransaction { tx -> ListDocs.toList(tx.get(session.list(listId)))?.takeIf { !it.deleting } }

    private fun Exception?.isDenial() = this is FirebaseFirestoreException && code == Code.PERMISSION_DENIED

    /** One write as queued: its change's [number] in [changes] and how often it was sent, the first time 1. */
    private data class Sent(
        val listId: String,
        val change: ListChange,
        val uid: String,
        val number: Long,
        val sends: Int,
    )
}
