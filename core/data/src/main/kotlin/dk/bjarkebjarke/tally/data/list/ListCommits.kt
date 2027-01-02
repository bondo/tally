package dk.bjarkebjarke.tally.data.list

import com.google.android.gms.tasks.Task
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.data.session.hasRoom
import dk.bjarkebjarke.tally.data.session.transaction
import dk.bjarkebjarke.tally.data.shape.ListPayloads
import dk.bjarkebjarke.tally.data.shape.toFirestore
import dk.bjarkebjarke.tally.domain.list.AfterDenial
import dk.bjarkebjarke.tally.domain.list.CountedWrites
import dk.bjarkebjarke.tally.domain.list.DeniedLists
import dk.bjarkebjarke.tally.domain.list.DeniedWrite
import dk.bjarkebjarke.tally.domain.list.ItemDenial
import dk.bjarkebjarke.tally.domain.list.ListChange
import dk.bjarkebjarke.tally.domain.list.ListChanges
import dk.bjarkebjarke.tally.domain.list.ListSchema
import dk.bjarkebjarke.tally.domain.list.TallyList
import dk.bjarkebjarke.tally.domain.list.Wanted
import java.time.Instant

/** The read of the list after a denial of a write on it: its Firestore instance, list id; null when it is not there. */
internal typealias ListReadBack = (FirebaseFirestore, String) -> Task<TallyList?>

/**
 * The new lists and renames of [FirestoreLists] and what follows a denial (M2-128.2, SYNC-02.6), as [ItemCommits] does
 * for items: the list read back, [ListChanges.classify], then a drop, one resend (none on a list read-only for this
 * app, LIST-01.8) or an [ItemDenial] of the list itself on the session's denials ([CountedWrites.after]). Only while
 * the process lives, as there; the next start checks the rest (M2-213). M2-128.4.1: the item changes denied behind a
 * denied new list are held till it is answered ([DeniedLists]): then given back, lost with it, or dropped with a list
 * deleted here. [classified], [readBack]: the tests' seams.
 */
internal class ListCommits(
    private val session: FirestoreSession,
    private val auth: FirebaseAuth,
    private val classified: (DeniedWrite) -> Unit,
    private val readBack: ListReadBack = session::serverList,
) {
    private val changes = ListChanges()

    /** [change] of [listId] by [uid], not awaited; whether it was queued, as [queue] says. [was]: as [Wanted.was]. */
    fun commit(
        listId: String,
        change: ListChange,
        uid: String,
        was: Instant? = null,
    ): Boolean = queue(Sent(listId, change, uid, changes.note(listId, change.name), 1, was))

    /** This client deletes [listId]: what is denied of it from before is no longer wanted, even if its create lands. */
    fun deleted(listId: String) {
        changes.note(listId, null)
        session.deniedLists.gone(listId).forEach(HeldChange::dropped)
        session.keptLists.gone(listId)
        session.queued?.dropped(listId)
    }

    /** [sent] queued, and its denial followed; false and nothing queued on the instance a sign-out terminated. */
    private fun queue(sent: Sent): Boolean {
        val (listId, change) = sent
        val db = session.firestore()
        val kind = change.kind?.name
        val write =
            try {
                // nothing in here suspends, so the IllegalStateException is never a CancellationException
                if (kind == null) {
                    session.list(listId).update(ListPayloads.listName(change.name).toFirestore())
                } else {
                    val new = ListPayloads.list(kind, change.name, sent.uid, ListSchema.KNOWN_VERSION)
                    session.list(listId).set(new.toFirestore())
                }
            } catch (expected: IllegalStateException) {
                return false
            }
        val entry = session.queued?.queued(listId, null, Wanted(was = sent.was))
        session.awaitedAtSignOut(write) { done ->
            val denied = done.exception.isDenial()
            if (kind != null) {
                changes.createAnswered(listId, denied)
                if (denied) {
                    session.deniedLists.createDenied(listId)
                    session.keptLists.refused(listId)
                } else {
                    back(listId, landed = done.isSuccessful)
                }
            }
            if (done.isSuccessful) session.followed(entry)
            if (denied) denied(sent, db, entry)
        }
        return true
    }

    /**
     * [sent], denied: classified on the list as the server holds it ([serverList]; null: not there or being deleted),
     * and followed; told of as not saved when the server was never answered for it (M2-322); nothing for a user signed
     * out since ([FirestoreSession.readBack]); its [entry] in the record is then forgotten, a resend having its own,
     * but one told of only once its message was shown, a new list with all that was queued on it (M2-213.4); a rename
     * denied as its list's create was is left to that create, whose message takes it along.
     */
    private fun denied(
        sent: Sent,
        db: FirebaseFirestore,
        entry: String?,
    ) {
        val new = sent.change.kind != null
        session.readBack(auth, sent.uid, db, { readBack(db, sent.listId) }) { read, _ ->
            if (read != null) {
                val answered = read.answered()
                val server = if (read.isSuccessful) read.result?.takeIf { !it.deleting } else null
                if (server != null) changes.createAnswered(sent.listId, denied = false)
                val kind = changes.classify(sent.listId, sent.number, sent.change, server?.name, answered)
                val after = followed(sent, kind, entry, answered && server?.editable != false)
                if (new) createFollowed(sent.listId, kind, after)
                val left = !new && server == null && kind == DeniedWrite.Superseded
                if (after != AfterDenial.Show && !left) session.followed(entry)
                classified(kind)
            } else if (new) {
                createNotFollowed(sent.listId)
            }
        }
    }

    /**
     * What follows [sent], noted as [entry] and denied as [kind]: a drop, a resend, or that the user is told that it is
     * lost, as one that the phone has no room to send again is (M2-372.2).
     */
    private fun followed(
        sent: Sent,
        kind: DeniedWrite,
        entry: String?,
        editable: Boolean,
    ): AfterDenial {
        val after = CountedWrites.after(kind, sent.sends, editable)
        val full = after == AfterDenial.Resend && !session.hasRoom(sent.listId, null) { refused(sent, entry) }
        if (after == AfterDenial.Show) {
            session.told.tryEmit(ItemDenial(sent.listId, null, kind, onShown = refused(sent, entry)))
        } else if (after == AfterDenial.Resend && !full) {
            queue(sent.copy(change = changes.again(sent.listId, sent.change), sends = sent.sends + 1))
        }
        return if (full) AfterDenial.Show else after
    }

    /** Marks [sent], noted as [entry], as lost, a new list with all on it: what forgets it once that was shown. */
    private fun refused(
        sent: Sent,
        entry: String?,
    ): () -> Unit = if (sent.change.kind != null) session.refused(sent.listId, null) else session.refused(listOf(entry))

    /** The denied create of [listId], of [kind], was followed by [after]: sent again, it still holds what it held. */
    private fun createFollowed(
        listId: String,
        kind: DeniedWrite,
        after: AfterDenial,
    ) {
        if (after == AfterDenial.Resend) return
        if (after == AfterDenial.Show) {
            session.deniedLists.lost(listId).forEach(HeldChange::lost)
            session.keptLists.gone(listId)
        } else if (kind == DeniedWrite.Superseded) {
            session.deniedLists.gone(listId).forEach(HeldChange::dropped)
        } else {
            back(listId) // found
        }
    }

    /**
     * The denied create of [listId] is not followed after a sign-out: what it held is given back, for each to end
     * its own way; not on a list deleted here before its first denial, which [DeniedLists] did not note.
     */
    private fun createNotFollowed(listId: String) =
        if (changes.deleted(listId)) {
            session.deniedLists.gone(listId).forEach(HeldChange::dropped)
        } else {
            back(listId)
        }

    /** What the denied create of [listId] held is followed now, in order; [landed]: as that create just landed. */
    private fun back(
        listId: String,
        landed: Boolean = false,
    ) = session.deniedLists.back(listId).forEach { it.back(landed) }

    /** One write as queued: its change's [number] in [changes] and how often it was sent, the first time 1. */
    private data class Sent(
        val listId: String,
        val change: ListChange,
        val uid: String,
        val number: Long,
        val sends: Int,
        val was: Instant?,
    )
}

/** The list as the server holds it, read in a transaction, which reads no write pending here; null: not there. */
internal fun FirestoreSession.serverList(
    db: FirebaseFirestore,
    listId: String,
): Task<TallyList?> = db.transaction<TallyList?> { tx -> ListDocs.toList(tx.get(list(listId))) }
