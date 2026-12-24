package dk.bjarkebjarke.tally.data.list

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Transaction
import dk.bjarkebjarke.tally.data.household.started
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.list.Held
import dk.bjarkebjarke.tally.domain.list.ServerCopy
import dk.bjarkebjarke.tally.domain.list.Wanted
import kotlinx.coroutines.tasks.await

/** The items of a list one transaction reads at most: one after the other, so a long list does not outlast it. */
private const val ITEMS = 100

/**
 * [ServerCopy] over Firestore (M2-213): read in transactions, as [serverView] does, so that no write pending here
 * shows, each of the list and at most [ITEMS] of its items.
 */
class FirestoreServerCopy(
    private val session: FirestoreSession,
    private val auth: FirebaseAuth,
) : ServerCopy {
    /** The app's: on the default Firebase app's Auth. */
    constructor(session: FirestoreSession) : this(session, FirebaseAuth.getInstance())

    override suspend fun sent(): Boolean = session.awaitPendingWrites()

    override suspend fun read(
        listId: String,
        itemIds: Set<String>,
    ): Map<String?, Held>? {
        val uid = auth.currentUser?.uid ?: return null
        return inParts(itemIds, ITEMS) { part(uid, listId, it) }
    }

    /** [read] of one part of the items; a denied one is of a list not readable, any other failure is no answer. */
    private suspend fun part(
        uid: String,
        listId: String,
        itemIds: List<String>,
    ): Map<String?, Held>? {
        val db = session.firestore()
        val read = started { db.runTransaction { tx -> held(tx, listId, itemIds) } }
        val held =
            try {
                read.await()
            } catch (expected: FirebaseFirestoreException) {
                emptyMap()
            }
        return held.takeIf { session.follows(read, auth, uid, db) }
    }

    private fun held(
        tx: Transaction,
        listId: String,
        itemIds: List<String>,
    ): Map<String?, Held> {
        val list = tx.get(session.list(listId))
        if (!list.exists() || list.getBoolean(ListDeletePass.DELETING) == true) return emptyMap()
        val items = itemIds.map { tx.get(session.items(listId).document(it)) }.filter { it.exists() }
        return items.associate<DocumentSnapshot, String?, Held> { it.id to held(it) } + (null to held(list))
    }

    private fun held(doc: DocumentSnapshot) = Held(doc.getBoolean(HAVE) ?: false, ListDocs.instant(doc, UPDATED_AT))
}

/** [ids] read [size] at a time, once for none, as one answer; null or empty as soon as one [part] is. */
internal suspend fun inParts(
    ids: Set<String>,
    size: Int,
    part: suspend (List<String>) -> Map<String?, Held>?,
): Map<String?, Held>? {
    val all = mutableMapOf<String?, Held>()
    for (some in ids.chunked(size).ifEmpty { listOf(emptyList()) }) {
        val held = part(some)
        if (held.isNullOrEmpty()) return held
        all += held
    }
    return all
}

/** What a write just queued wants of [itemId], or of the list itself, noted in the record: the entry's id. */
internal fun FirestoreSession.noted(
    listId: String,
    itemId: String?,
    wanted: Wanted,
): String? = queued?.queued(listId, itemId, wanted)

/** The writes noted as [entries] landed, or what follows their denial is done: they are forgotten. */
internal fun FirestoreSession.followed(entries: List<String?>) =
    entries.filterNotNull().forEach { queued?.answered(it) }
