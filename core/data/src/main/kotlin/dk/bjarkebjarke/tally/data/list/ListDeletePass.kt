package dk.bjarkebjarke.tally.data.list

import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.household.started
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.list.ListDeletion
import kotlinx.coroutines.tasks.await

/**
 * The pass of PLAN 3.1 Delete list (M2.md L4, #208) on [list], whose `deleting` flag was queued: once [acknowledged]
 * says the server holds the flag, the items are read from the server once (no item added before the flag reached the
 * server is missed) and deleted in pages of [PAGE] (L10), then the list. While flagged, a page may hold items another
 * finisher deleted already; once the list is gone every step is denied. On a denied step the list is read again from
 * the server: a denied read (gone or no longer readable, which the client cannot tell apart) or a list no longer
 * flagged ends the pass as [ListDeletion.Deleted], with no SYNC-02 message; only a list still flagged has its items
 * read again and the pass retried, at most [PASSES] passes in all, so it never loops. Any other failure (no
 * connection for a server read, the instance a sign-out terminated) ends it as [ListDeletion.Left]. [after] runs after
 * each [PassStep] (tests).
 */
internal class ListDeletePass(
    private val session: FirestoreSession,
    private val list: DocumentReference,
    private val after: suspend (PassStep) -> Unit,
) {
    suspend fun run(acknowledged: suspend () -> Unit): ListDeletion {
        repeat(PASSES) { pass ->
            val ended =
                try {
                    if (pass == 0) acknowledged()
                    deleteAll()
                    ListDeletion.Deleted
                } catch (e: FirebaseFirestoreException) {
                    if (e.code == Code.PERMISSION_DENIED) afterDenial() else ListDeletion.Left
                }
            if (ended != null) return ended
        }
        return ListDeletion.Left
    }

    private suspend fun deleteAll() {
        val items = started { list.collection("items").get(Source.SERVER) }.await().documents.map { it.reference }
        after(PassStep.READ)
        items.chunked(PAGE).forEach { page ->
            started {
                session
                    .firestore()
                    .batch()
                    .apply { page.forEach(::delete) }
                    .commit()
            }.await()
            after(PassStep.PAGE)
        }
        started { list.delete() }.await()
    }

    /** The list read again from the server: null (retry) while still flagged; finished when denied or not flagged. */
    private suspend fun afterDenial(): ListDeletion? =
        try {
            val flagged = started { list.get(Source.SERVER) }.await().getBoolean(DELETING) == true
            if (flagged) null else ListDeletion.Deleted
        } catch (e: FirebaseFirestoreException) {
            if (e.code == Code.PERMISSION_DENIED) ListDeletion.Deleted else ListDeletion.Left
        }

    companion object {
        const val PAGE = 5
        const val PASSES = 3
        const val DELETING = "deleting"
    }
}
