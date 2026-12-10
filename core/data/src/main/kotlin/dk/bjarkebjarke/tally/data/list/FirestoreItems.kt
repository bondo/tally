package dk.bjarkebjarke.tally.data.list

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.EventListener
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.SnapshotMetadata
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.ListValidation
import dk.bjarkebjarke.tally.domain.list.CountedWrites
import dk.bjarkebjarke.tally.domain.list.DeniedWrite
import dk.bjarkebjarke.tally.domain.list.ItemAdd
import dk.bjarkebjarke.tally.domain.list.ItemBatch
import dk.bjarkebjarke.tally.domain.list.ItemChange
import dk.bjarkebjarke.tally.domain.list.ItemEdits
import dk.bjarkebjarke.tally.domain.list.ItemField
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemNotice
import dk.bjarkebjarke.tally.domain.list.ItemSave
import dk.bjarkebjarke.tally.domain.list.ItemWrite
import dk.bjarkebjarke.tally.domain.list.Items
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.OpenList
import dk.bjarkebjarke.tally.domain.list.TallyList
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.tasks.await
import java.time.Year
import java.time.ZoneOffset

/**
 * [Items] over Firestore (M2-19, PLAN 3.1 Items, 3.2). An open list is two snapshot listeners, the list doc and its
 * items, removed when the collector stops; each reports its `hasPendingWrites` to the session as the overview's do
 * (M2.md L19), under a name of its own per list. Writes are queued and not awaited, as in [FirestoreLists]; an add and
 * a flip are M2-06's counted batches, an edit an `update()` of the changed fields only, never `set(merge)`, so an
 * edit of an item deleted meanwhile fails instead of bringing it back, and [notices] says so.
 */
class FirestoreItems(
    private val session: FirestoreSession,
    private val auth: FirebaseAuth,
    private val currentYear: () -> Int = { Year.now(ZoneOffset.UTC).value }, // the rules' request.time.year()
) : Items {
    constructor(session: FirestoreSession) : this(session, FirebaseAuth.getInstance())

    private val notices = MutableSharedFlow<ItemNotice>(extraBufferCapacity = NOTICE_BUFFER)

    override fun notices(): Flow<ItemNotice> = notices.asSharedFlow()

    override fun open(listId: String): Flow<OpenList> {
        val list =
            listen("open.$listId.list", { it.metadata }, { list(listId).addSnapshotListener(INCLUDE, it) }) {
                val read = it?.takeIf(DocumentSnapshot::exists)?.let(::tallyList)?.takeUnless(TallyList::deleting)
                when {
                    read != null -> OpenList.Open(read, emptyList())

                    it?.metadata?.isFromCache == true && !it.exists() -> OpenList.Loading

                    // the server answers next
                    else -> OpenList.AccessLost // gone, being deleted or not readable (SYNC-02)
                }
            }
        val items =
            listen("open.$listId.items", { it.metadata }, { items(listId).addSnapshotListener(INCLUDE, it) }) {
                it?.documents?.mapNotNull(::item)
            }
        return combine(list, items) { doc, read ->
            when {
                read == null -> OpenList.AccessLost
                doc is OpenList.Open -> doc.copy(items = read)
                else -> doc
            }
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
        val list = cachedList(listId)
        val invalid = list?.let { ItemEdits.input(it.kind, fields, currentYear()) }
        return when {
            uid == null || list == null -> {
                ItemAdd.Failed
            }

            invalid != null -> {
                ItemAdd.Invalid(invalid)
            }

            CountedWrites.isFull(list.itemCount) -> {
                ItemAdd.ListFull
            }

            else -> {
                val item = items(listId).document()
                val years =
                    listOfNotNull(
                        fields.releaseYear?.let { RELEASE to it },
                        fields.reReleaseYear?.let { RE_RELEASE to it },
                    )
                val created = mapOf(NAME to name(fields), HAVE to false, CREATED_BY to uid, CREATED_AT to NOW) + years
                val batch = checkNotNull(CountedWrites.batch(ItemChange.Create(item.id, false), null))
                commit(listId, batch, item, created + stamp(uid))
                ItemAdd.Added(item.id)
            }
        }
    }

    override suspend fun save(
        listId: String,
        itemId: String,
        fields: ItemFields,
    ): ItemSave {
        val uid = auth.currentUser?.uid
        val list = cachedList(listId)
        val invalid = list?.let { ItemEdits.input(it.kind, fields, currentYear()) }
        val ref = items(listId).document(itemId.ifBlank { UNKNOWN })
        val stored = if (uid == null || list == null || invalid != null) null else cached(ref)?.let(::item)
        return when {
            uid == null || list == null -> {
                ItemSave.Failed
            }

            invalid != null -> {
                ItemSave.Invalid(invalid)
            }

            stored == null -> {
                ItemSave.Removed
            }

            else -> {
                val before = ItemFields(stored.name, stored.have, stored.releaseYear, stored.reReleaseYear)
                val plan = ItemEdits.plan(itemId, before, fields)
                if (plan.changed.isNotEmpty()) {
                    val changes = plan.changed.associate { field -> value(field, fields) } + stamp(uid)
                    ref.update(changes).addOnFailureListener { denied(listId, ref, it) }
                }
                plan.flip?.let { flip ->
                    val batch = CountedWrites.batch(flip, stored.have)
                    batch?.let { commit(listId, it, ref, mapOf(HAVE to flip.have) + stamp(uid)) }
                }
                ItemSave.Saved
            }
        }
    }

    /** The item write of [batch] on [ref] with [fields] and, when it counts something, the list's counter update. */
    private fun commit(
        listId: String,
        batch: ItemBatch,
        ref: DocumentReference,
        fields: Map<String, Any>,
    ) {
        val write = session.firestore().batch()
        if (batch.write == ItemWrite.Create) write.set(ref, fields) else write.update(ref, fields)
        batch.countedItem?.let { counted ->
            val counts =
                listOf("itemCount" to batch.itemCountDelta, "haveCount" to batch.haveCountDelta)
                    .filter { it.second != 0 }
                    .associate { (key, delta) -> key to FieldValue.increment(delta.toLong()) }
            write.update(list(listId), counts + mapOf("countedItem" to counted, UPDATED_AT to NOW))
        }
        write.commit()
    }

    /**
     * An edit the server denied, classified as M2-06 does an edit's, on the server's answer: a missing item is "this
     * item was removed" (PLAN 3.2); a list gone, being deleted or not readable is access lost (SYNC-02). Anything else
     * shows nothing: the listener shows the server's state.
     */
    private fun denied(
        listId: String,
        ref: DocumentReference,
        error: Exception,
    ) {
        fun show(kind: DeniedWrite) = notices.tryEmit(ItemNotice(listId, ref.id, kind))
        val code = error.code()
        if (code == Code.NOT_FOUND) show(DeniedWrite.ItemRemoved)
        if (code != Code.PERMISSION_DENIED) return
        list(listId).get(Source.SERVER).addOnCompleteListener { read ->
            val doc = if (read.isSuccessful) read.result else null
            val list = doc?.takeIf(DocumentSnapshot::exists)?.let(::tallyList)?.takeUnless(TallyList::deleting)
            if (list != null) {
                ref.get(Source.SERVER).addOnSuccessListener { if (!it.exists()) show(DeniedWrite.ItemRemoved) }
            } else if (doc != null || read.exception.code() == Code.PERMISSION_DENIED) {
                show(DeniedWrite.AccessLost)
            }
        }
    }

    private fun list(listId: String) = session.firestore().collection("lists").document(listId.ifBlank { UNKNOWN })

    private fun items(listId: String) = list(listId).collection("items")

    /** The open list in the phone's copy, which its listener keeps; null when it is not there or being deleted. */
    private suspend fun cachedList(listId: String): TallyList? =
        cached(list(listId))?.let(::tallyList)?.takeUnless(TallyList::deleting)

    private suspend fun cached(ref: DocumentReference): DocumentSnapshot? =
        try {
            ref.get(Source.CACHE).await().takeIf { it.exists() }
        } catch (expected: FirebaseFirestoreException) {
            null // not in the copy, or the instance was terminated
        }

    private companion object {
        val INCLUDE = MetadataChanges.INCLUDE
        const val NOTICE_BUFFER = 16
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

private fun Exception?.code() = (this as? FirebaseFirestoreException)?.code

private fun name(fields: ItemFields) = ListValidation.normalizedItemName(fields.name)

/** A changed field's new value; a cleared year is removed. */
private fun value(
    field: ItemField,
    fields: ItemFields,
): Pair<String, Any> =
    when (field) {
        ItemField.Name -> NAME to name(fields)
        ItemField.ReleaseYear -> RELEASE to (fields.releaseYear ?: FieldValue.delete())
        ItemField.ReReleaseYear -> RE_RELEASE to (fields.reReleaseYear ?: FieldValue.delete())
    }

private fun stamp(uid: String) = mapOf(UPDATED_AT to NOW, "updatedBy" to uid)

private fun item(doc: DocumentSnapshot): ListItem? =
    doc.getString(NAME)?.let { name ->
        ListItem(
            id = doc.id,
            name = name,
            have = doc.getBoolean(HAVE) ?: false,
            releaseYear = doc.getLong(RELEASE)?.toInt(),
            reReleaseYear = doc.getLong(RE_RELEASE)?.toInt(),
            createdBy = doc.getString(CREATED_BY),
            createdAt = instant(doc, CREATED_AT),
            updatedAt = instant(doc, UPDATED_AT),
            updatedBy = doc.getString("updatedBy"),
        )
    }
