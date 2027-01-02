package dk.bjarkebjarke.tally.data.list

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestoreException
import dk.bjarkebjarke.tally.data.household.started
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.data.session.transaction
import dk.bjarkebjarke.tally.domain.list.Held
import dk.bjarkebjarke.tally.domain.list.ServerCopy
import kotlinx.coroutines.tasks.await

/** [ServerCopy] over Firestore (M2-213): read in a transaction, as [serverView], so no write pending here shows. */
class FirestoreServerCopy(
    private val session: FirestoreSession,
    private val auth: FirebaseAuth,
) : ServerCopy {
    /** The app's: on the default Firebase app's Auth, the session's. */
    constructor(session: FirestoreSession) : this(session, FirebaseAuth.getInstance())

    override suspend fun sent(): Boolean = session.awaitPendingWrites()

    /** A denied read is of a list not readable; any other failure, or a sign-out meanwhile, is no answer. */
    override suspend fun read(
        listId: String,
        itemIds: Set<String>,
    ): Map<String?, Held>? {
        val uid = auth.currentUser?.uid ?: return null
        val db = session.firestore()
        val read =
            started {
                val list = session.list(listId)
                val items = itemIds.map { session.items(listId).document(it) }
                db.transaction { tx -> held(tx.get(list)) { items.map(tx::get) } }
            }
        val held =
            try {
                read.await()
            } catch (expected: FirebaseFirestoreException) {
                emptyMap()
            }
        return held.takeIf { session.follows(read, auth, uid, db) }
    }

    private fun held(
        list: DocumentSnapshot,
        items: () -> List<DocumentSnapshot>,
    ): Map<String?, Held> {
        if (!list.exists() || list.getBoolean(ListDeletePass.DELETING) == true) return emptyMap()
        val there = items().filter { it.exists() }
        return there.associate<DocumentSnapshot, String?, Held> { it.id to held(it) } + (null to held(list))
    }

    private fun held(doc: DocumentSnapshot) = Held(doc.getBoolean(HAVE) ?: false, ListDocs.instant(doc, UPDATED_AT))
}

/** The write noted as [entry] in the record landed, or what follows its denial is done: it is forgotten. */
internal fun FirestoreSession.followed(entry: String?) {
    entry?.let { queued?.answered(it) }
}

/** The write noted as [entry] is done with: it is forgotten, unless it is marked as lost ([refused]). */
internal fun FirestoreSession.settled(entry: String?) {
    entry?.let { queued?.settled(it) }
}

/** The writes noted as [entries] are lost and told of: what forgets them once that was shown (M2-213.4). */
internal fun FirestoreSession.refused(entries: List<String?>): () -> Unit =
    queued?.refused(entries.filterNotNull().toSet()) ?: {}

/** As the other, for all noted of [listId], or of its [itemId] alone. */
internal fun FirestoreSession.refused(
    listId: String,
    itemId: String?,
): () -> Unit = queued?.refused(listId, itemId) ?: {}
