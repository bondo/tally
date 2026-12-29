package dk.bjarkebjarke.tally.data.list

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentReference
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.data.shape.UserPayloads
import dk.bjarkebjarke.tally.domain.list.PinnedLists
import dk.bjarkebjarke.tally.domain.list.Pinning
import dk.bjarkebjarke.tally.domain.list.canPin
import dk.bjarkebjarke.tally.domain.list.pinnedIds
import kotlinx.coroutines.flow.Flow

/**
 * [PinnedLists] over Firestore (M2-197.1.2, M2.md 8.2): `users/{uid}.pinned` of the user Firebase Auth has signed in,
 * on [session]'s instance. It follows the doc the app follows already, so a pin costs no read at app start. A pin or an
 * unpin is an `update()` of one id by array union or remove, queued and never waited for, so pins made on two phones
 * offline both stay (N2), and one that arrives after the account is deleted does not bring the doc back.
 */
class FirestorePinnedLists(
    session: FirestoreSession,
    auth: FirebaseAuth,
) : PinnedLists {
    constructor(session: FirestoreSession) : this(session, FirebaseAuth.getInstance())

    private val marks = MyListMarks(session, auth, "pinned", ::pinnedIds)

    override fun pinned(): Flow<Set<String>> = marks.ids()

    override suspend fun pin(listId: String): Pinning {
        val doc = marks.doc()
        return when {
            doc == null -> Pinning.Failed

            // The rules refuse a list past the limit (N1), so it is not queued at all (N9).
            !canPin(marks.cached(doc), listId) -> Pinning.Full

            else -> queue(doc, listId, UserPayloads.pin(listId))
        }
    }

    override suspend fun unpin(listId: String): Pinning {
        val doc = marks.doc() ?: return Pinning.Failed
        return queue(doc, listId, UserPayloads.unpin(listId))
    }

    private fun queue(
        doc: DocumentReference,
        listId: String,
        fields: Map<String, Any?>,
    ): Pinning = if (marks.queue(doc, listId, fields)) Pinning.Sent else Pinning.Failed
}
