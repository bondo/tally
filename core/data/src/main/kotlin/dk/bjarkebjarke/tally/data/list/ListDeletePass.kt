package dk.bjarkebjarke.tally.data.list

import com.google.android.gms.tasks.Task
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.household.started
import dk.bjarkebjarke.tally.domain.list.ListDeletion
import kotlinx.coroutines.tasks.await

/**
 * The pass of PLAN 3.1 Delete list (M2.md L4, #208) on [list], whose `deleting` flag was queued: once [acknowledged]
 * says the server holds it, the items are read from the server once and deleted in pages of [PAGE] (L10), then the
 * list, all on [list]'s instance. A denied step reads the list again from the server: denied (gone or no longer
 * readable, which a client cannot tell apart) is [ListDeletion.Deleted], with no SYNC-02 message; still flagged reads
 * the items again and retries, at most [PASSES] passes in all; readable and not flagged (the flag itself was denied;
 * it never goes back) is [ListDeletion.Failed]. Any other failure (offline server read, an instance a sign-out
 * terminated) is [ListDeletion.Left]; a call in flight on an instance being terminated may never answer, which only
 * holds the caller's coroutine. [after] runs after each [PassStep] (tests).
 */
internal class ListDeletePass(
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
                list.firestore
                    .batch()
                    .apply { page.forEach(::delete) }
                    .commit()
            }.await()
            after(PassStep.PAGE)
        }
        started { list.delete() }.await()
    }

    /** The list read again from the server: null (retry) while still flagged. */
    private suspend fun afterDenial(): ListDeletion? =
        try {
            val flagged = started { list.get(Source.SERVER) }.await().getBoolean(DELETING) == true
            if (flagged) null else ListDeletion.Failed
        } catch (e: FirebaseFirestoreException) {
            if (e.code == Code.PERMISSION_DENIED) ListDeletion.Deleted else ListDeletion.Left
        }

    companion object {
        const val PAGE = 5
        const val PASSES = 3
        const val DELETING = "deleting"
        private const val UPDATED_AT = "updatedAt"

        /** Update list shape 4, queued: `deleting` and `updatedAt`; null on the instance a sign-out terminated. */
        fun flag(document: DocumentReference): Task<*>? =
            try {
                // not a suspend function, so the IllegalStateException is never a CancellationException
                document.update(mapOf(DELETING to true, UPDATED_AT to FieldValue.serverTimestamp()))
            } catch (expected: IllegalStateException) {
                null
            }
    }
}
