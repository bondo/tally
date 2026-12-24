package dk.bjarkebjarke.tally.data.list

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.household.started
import dk.bjarkebjarke.tally.data.household.usersDoc
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.data.shape.UserPayloads
import dk.bjarkebjarke.tally.data.shape.toFirestore
import dk.bjarkebjarke.tally.domain.list.PinnedLists
import dk.bjarkebjarke.tally.domain.list.Pinning
import dk.bjarkebjarke.tally.domain.list.canPin
import dk.bjarkebjarke.tally.domain.list.pinnedIds
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull

/**
 * [PinnedLists] over Firestore (M2-197.1.2, M2.md 8.2): `users/{uid}.pinned` of the user Firebase Auth has signed in,
 * on [session]'s instance. It follows the doc the app follows already, so a pin costs no read at app start. A pin or an
 * unpin is an `update()` of one id by array union or remove, queued and never waited for, so pins made on two phones
 * offline both stay (N2), and one that arrives after the account is deleted does not bring the doc back.
 */
class FirestorePinnedLists(
    private val session: FirestoreSession,
    private val auth: FirebaseAuth,
) : PinnedLists {
    constructor(session: FirestoreSession) : this(session, FirebaseAuth.getInstance())

    override fun pinned(): Flow<Set<String>> =
        usersDoc(session, auth) { _, doc -> pinnedIds(doc.get(PINNED)) }
            .map { it.orEmpty() }
            .distinctUntilChanged()

    override suspend fun pin(listId: String): Pinning {
        val doc = myDoc()
        return when {
            doc == null -> Pinning.Failed

            // The rules refuse a list past the limit (N1), so it is not queued at all (N9).
            !canPin(cachedPins(doc), listId) -> Pinning.Full

            else -> queue(doc, UserPayloads.pin(listId))
        }
    }

    override suspend fun unpin(listId: String): Pinning {
        val doc = myDoc() ?: return Pinning.Failed
        return queue(doc, UserPayloads.unpin(listId))
    }

    /** `users/{uid}`; null when signed out or on a terminated instance (a sign-out is under way). */
    private fun myDoc(): DocumentReference? {
        val uid = auth.currentUser?.uid ?: return null
        return try {
            session.firestore().document("users/$uid")
        } catch (expected: IllegalStateException) {
            null
        }
    }

    /** The pins the phone holds, pending ones too; none when it does not know the doc. */
    private suspend fun cachedPins(doc: DocumentReference): Set<String> =
        try {
            withTimeoutOrNull(CACHE_READ_MS) { pinnedIds(started { doc.get(Source.CACHE) }.await().get(PINNED)) }
                .orEmpty()
        } catch (expected: FirebaseFirestoreException) {
            emptySet() // an unknown doc, or `started`'s terminated instance: the rules still hold the limit
        }

    private fun queue(
        doc: DocumentReference,
        fields: Map<String, Any?>,
    ): Pinning {
        // Not awaited: it shows at once and is sent when there is a connection (LIST-05.5).
        val write = started { doc.update(fields.toFirestore()) }
        return if (write.isComplete && !write.isSuccessful) Pinning.Failed else Pinning.Sent
    }

    private companion object {
        const val PINNED = "pinned"

        /** A cache read takes milliseconds; one on an instance terminated meanwhile never answers. */
        const val CACHE_READ_MS = 2_000L
    }
}
