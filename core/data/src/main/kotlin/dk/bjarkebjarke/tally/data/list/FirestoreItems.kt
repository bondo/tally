package dk.bjarkebjarke.tally.data.list

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.EventListener
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.SnapshotMetadata
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.ListValidation
import dk.bjarkebjarke.tally.domain.list.CountedWrites
import dk.bjarkebjarke.tally.domain.list.ItemAdd
import dk.bjarkebjarke.tally.domain.list.ItemBatch
import dk.bjarkebjarke.tally.domain.list.ItemChange
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemWrite
import dk.bjarkebjarke.tally.domain.list.Items
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.OpenList
import dk.bjarkebjarke.tally.domain.list.TallyList
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.tasks.await
import java.time.Year
import java.time.ZoneOffset

/**
 * [Items] over Firestore (M2-19, PLAN 3.1 Items, 3.2). An open list is two snapshot listeners, the list doc and its
 * items, removed when the collector stops; each reports its `hasPendingWrites` to the session as the overview's do
 * (M2.md L19), under a name of its own per list. Writes are queued and not awaited, as in [FirestoreLists]: an add is
 * M2-06's counted batch, which the open list's copy of the list doc plans (its `itemCount` for the cap of L8).
 */
class FirestoreItems(
    private val session: FirestoreSession,
    private val auth: FirebaseAuth,
    private val currentYear: () -> Int = { Year.now(ZoneOffset.UTC).value }, // the rules' request.time.year()
) : Items {
    constructor(session: FirestoreSession) : this(session, FirebaseAuth.getInstance())

    override fun open(listId: String): Flow<OpenList> {
        val list =
            listen("open.$listId.list", { it.metadata }, { list(listId).addSnapshotListener(INCLUDE, it) }) {
                val read = it?.takeIf(DocumentSnapshot::exists)?.let(ListDocs::toList)?.takeUnless(TallyList::deleting)
                // Not in the copy: loading till the server answers; else gone, being deleted or unreadable (SYNC-02).
                when {
                    read != null -> OpenList.Open(read, emptyList())
                    it?.metadata?.isFromCache == true && !it.exists() -> OpenList.Loading
                    else -> OpenList.AccessLost
                }
            }
        val items =
            listen("open.$listId.items", { it.metadata }, { items(listId).addSnapshotListener(INCLUDE, it) }) {
                it?.let { snap -> snap.documents.mapNotNull(::item) to snap.metadata.isFromCache }
            }
        // An empty copy of a list with items has not read them yet. Access lost is final: the flow ends there, so a
        // later offline snapshot of the gone list cannot turn it back into loading.
        return combine(list, items) { doc, read ->
            when {
                read == null -> OpenList.AccessLost
                doc !is OpenList.Open -> doc
                read.first.isEmpty() && read.second && doc.list.itemCount > 0 -> OpenList.Loading
                else -> doc.copy(items = read.first)
            }
        }.transformWhile {
            emit(it)
            it != OpenList.AccessLost
        }
    }

    /** One listener's reads, null for a failed one; it reports and detaches under [key] as the overview's do. */
    private fun <S, T> listen(
        key: String,
        metadata: (S) -> SnapshotMetadata,
        register: (EventListener<S>) -> ListenerRegistration,
        read: (S?) -> T,
    ): Flow<T> =
        callbackFlow {
            val registration =
                register { snap, error ->
                    val ok = snap?.takeIf { error == null }
                    if (ok == null) {
                        session.unsent.detach(key)
                    } else {
                        session.unsent.report(key, metadata(ok).hasPendingWrites())
                    }
                    trySend(read(ok))
                }
            awaitClose {
                registration.remove()
                session.unsent.detach(key)
            }
        }

    override suspend fun add(
        listId: String,
        fields: ItemFields,
    ): ItemAdd {
        val uid = auth.currentUser?.uid
        val refused = refusal(fields, uid, cachedList(listId))
        if (refused != null || uid == null) return refused ?: ItemAdd.Failed
        val item = items(listId).document()
        val set =
            listOfNotNull(fields.releaseYear?.let { RELEASE to it }, fields.reReleaseYear?.let { RE_RELEASE to it })
        val created =
            mapOf(NAME to ListValidation.normalizedItemName(fields.name), HAVE to false, CREATED_BY to uid) +
                (CREATED_AT to NOW) + set
        commit(listId, checkNotNull(CountedWrites.batch(ItemChange.Create(item.id, false), null)), item, created, uid)
        return ItemAdd.Added(item.id)
    }

    /** Why [fields] cannot be added: the name first, then a list not in the copy, the years, the cap of M2.md L8. */
    private fun refusal(
        fields: ItemFields,
        uid: String?,
        list: TallyList?,
    ): ItemAdd? {
        val name = ListValidation.itemName(fields.name)
        val years = list?.let { ListValidation.years(it.kind, fields.releaseYear, fields.reReleaseYear, currentYear()) }
        return when {
            name != null -> ItemAdd.InvalidName(name)
            uid == null || list == null -> ItemAdd.Failed
            years != null -> ItemAdd.InvalidYears(years)
            CountedWrites.isFull(list.itemCount) -> ItemAdd.ListFull
            else -> null
        }
    }

    /**
     * The item write of [batch] on [ref] with [fields], stamped by [uid], and, when it counts something, the list's
     * counter update (M2.md L2). M2-19.1 and M2-20 send their flips through it too.
     */
    private fun commit(
        listId: String,
        batch: ItemBatch,
        ref: DocumentReference,
        fields: Map<String, Any>,
        uid: String,
    ) {
        val stamped = fields + mapOf(UPDATED_AT to NOW, "updatedBy" to uid)
        val write = session.firestore().batch()
        if (batch.write == ItemWrite.Create) write.set(ref, stamped) else write.update(ref, stamped)
        batch.countedItem?.let { counted ->
            val counts =
                listOf("itemCount" to batch.itemCountDelta, "haveCount" to batch.haveCountDelta)
                    .filter { it.second != 0 }
                    .associate { (key, delta) -> key to FieldValue.increment(delta.toLong()) }
            write.update(list(listId), counts + mapOf("countedItem" to counted, UPDATED_AT to NOW))
        }
        write.commit()
    }

    private fun list(listId: String) = session.firestore().collection("lists").document(listId.ifBlank { UNKNOWN })

    private fun items(listId: String) = list(listId).collection("items")

    /** The open list in the phone's copy, which its listener keeps; null when it is not there or being deleted. */
    private suspend fun cachedList(listId: String): TallyList? =
        cached(list(listId))?.let(ListDocs::toList)?.takeUnless(TallyList::deleting)

    private suspend fun cached(ref: DocumentReference): DocumentSnapshot? =
        try {
            ref.get(Source.CACHE).await().takeIf { it.exists() }
        } catch (expected: FirebaseFirestoreException) {
            null // not in the copy, or the instance was terminated
        }

    private companion object {
        val INCLUDE = MetadataChanges.INCLUDE
        const val UNKNOWN = "unknown"
    }
}

private const val NAME = "name"
private const val HAVE = "have"
private const val RELEASE = "releaseYear"
private const val RE_RELEASE = "reReleaseYear"
private const val CREATED_BY = "createdBy"
private const val CREATED_AT = "createdAt"
private const val UPDATED_AT = "updatedAt"
private val NOW: FieldValue = FieldValue.serverTimestamp()

private fun item(doc: DocumentSnapshot): ListItem? =
    doc.getString(NAME)?.let { name ->
        ListItem(
            id = doc.id,
            name = name,
            have = doc.getBoolean(HAVE) ?: false,
            releaseYear = doc.getLong(RELEASE)?.toInt(),
            reReleaseYear = doc.getLong(RE_RELEASE)?.toInt(),
            createdBy = doc.getString(CREATED_BY),
            createdAt = ListDocs.instant(doc, CREATED_AT),
            updatedAt = ListDocs.instant(doc, UPDATED_AT),
            updatedBy = doc.getString("updatedBy"),
        )
    }
