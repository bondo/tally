package dk.bjarkebjarke.tally.data.list

import com.google.android.gms.tasks.Task
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.household.started
import dk.bjarkebjarke.tally.domain.list.ListDeletion
import dk.bjarkebjarke.tally.domain.list.ListSchema
import kotlinx.coroutines.tasks.await

/**
 * The pass of PLAN 3.1 Delete list (M2.md L4, #208) on [list], whose `deleting` flag was queued: once [run]'s
 * `acknowledged` says the server holds it, the list and its items are read from the server once and the items deleted
 * in pages of [PAGE] (L10), then the list, in one batch with its order document when it ever had one (M2.md K19; none
 * can start once the list is flagged), all on [list]'s instance. Between them goes its history ([HistoryDeletePass],
 * M3.md H11): when some of it is only its creator's to delete, a member's pass ends there, as [ListDeletion.Deleted],
 * and the creator's next start does the rest. A denied step reads the list again from the server: denied (gone or no
 * longer readable, which a client cannot tell apart) or answered with no list is [ListDeletion.Deleted], with no
 * SYNC-02 message; still flagged reads the list and its items again and retries, at most [PASSES] passes in all;
 * readable and not flagged (the flag itself was denied; it never goes back) is [ListDeletion.Failed], or
 * [ListDeletion.ReadOnly] when a newer app wrote the list. Any other failure (offline server read, an instance a
 * sign-out terminated) is [ListDeletion.Left]; a call in flight on an instance being terminated may never answer, which
 * only holds the caller's coroutine. [uid] is the signed-in user's; [after] runs after each [PassStep] (tests).
 */
internal class ListDeletePass(
    private val list: DocumentReference,
    private val uid: String,
    private val after: suspend (PassStep) -> Unit,
    private val read: () -> Task<DocumentSnapshot> = { list.get(Source.SERVER) },
) {
    suspend fun run(acknowledged: suspend () -> Unit): ListDeletion {
        repeat(PASSES) { pass ->
            val ended =
                try {
                    if (pass == 0) acknowledged()
                    deleteAll()
                    ListDeletion.Deleted
                } catch (e: FirebaseFirestoreException) {
                    if (e.isDenial()) ended(started(read).ended()) else ListDeletion.Left
                }
            if (ended != null) return ended
        }
        return ListDeletion.Left
    }

    private suspend fun deleteAll() {
        val answer = started { list.get(Source.SERVER) } // the phone's copy may not know of another phone's order
        val items = started { list.collection("items").get(Source.SERVER) }.await().documents.map { it.reference }
        val stored = answer.await()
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
        if (!HistoryDeletePass(stored, uid, after).run()) return
        started {
            list.firestore
                .batch()
                .apply { if (hasHandOrder(stored)) delete(handOrderDoc(list)) }
                .delete(list)
                .commit()
        }.await()
    }

    /** How the delete ended, by the [check] of the list after a denial: null (retry) while still flagged. */
    fun ended(check: Task<DocumentSnapshot>): ListDeletion? {
        if (!check.isSuccessful) return if (check.exception.isDenial()) ListDeletion.Deleted else ListDeletion.Left
        val list = check.result
        return when {
            !list.exists() -> ListDeletion.Deleted
            list.getBoolean(DELETING) == true -> null
            !ListSchema.editable(ListDocs.schemaVersion(list)) -> ListDeletion.ReadOnly
            else -> ListDeletion.Failed
        }
    }

    companion object {
        const val PAGE = 5
        const val PASSES = 3
        const val DELETING = "deleting"
    }
}
