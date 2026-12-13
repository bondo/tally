package dk.bjarkebjarke.tally.data.list

import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.DocumentSnapshot.ServerTimestampBehavior.NONE
import com.google.firebase.firestore.EventListener
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.SnapshotMetadata
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.household.started
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.ListValidation
import dk.bjarkebjarke.tally.domain.list.CountedWrites
import dk.bjarkebjarke.tally.domain.list.DeniedWrite
import dk.bjarkebjarke.tally.domain.list.ItemAdd
import dk.bjarkebjarke.tally.domain.list.ItemBatch
import dk.bjarkebjarke.tally.domain.list.ItemChange
import dk.bjarkebjarke.tally.domain.list.ItemDelete
import dk.bjarkebjarke.tally.domain.list.ItemDenial
import dk.bjarkebjarke.tally.domain.list.ItemField
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemSave
import dk.bjarkebjarke.tally.domain.list.ItemSavePlan
import dk.bjarkebjarke.tally.domain.list.ItemTick
import dk.bjarkebjarke.tally.domain.list.ItemUndo
import dk.bjarkebjarke.tally.domain.list.ItemWrite
import dk.bjarkebjarke.tally.domain.list.Items
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.OpenList
import dk.bjarkebjarke.tally.domain.list.TallyList
import dk.bjarkebjarke.tally.domain.list.UndoAdder
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.time.Year
import java.time.ZoneOffset
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * [Items] over Firestore (M2-19, PLAN 3.1 Items, 3.2). An open list is two snapshot listeners, the list doc and its
 * items, removed when the collector stops; each reports its `hasPendingWrites` to the session as the overview's do
 * (M2.md L19), under a name of its own per list. Writes are queued and not awaited, as in [FirestoreLists]: an add is
 * M2-06's counted batch, which the open list's copy of the list doc plans (its `itemCount` for the cap of L8); a Save
 * is M2-19.1's split of [ItemSavePlan] on the open list's copy of the item; an Undo is a counted create of the deleted
 * item (M2-20.3). Per-process state: a delete notes an unsent add's estimated `createdAt`, which only an Undo through
 * the same instance reads, so it is bound `@Singleton` (the app's ListModule and its test module, M2-31.1) and a delete
 * and its Undo go through one instance. An open list's first state read from the server runs the lazy anonymise of
 * former members beside the screen ([FirestoreFormerMembers], M2-25.2).
 */
class FirestoreItems internal constructor(
    private val session: FirestoreSession,
    private val auth: FirebaseAuth,
    private val currentYear: () -> Int,
    private val formerMembers: FirestoreFormerMembers, // the tests' seam
    @Suppress("UnusedPrivateProperty") // justified: a stub for the failing tests, replaced in the next commit
    private val classified: (DeniedWrite) -> Unit = {}, // the tests' seam
) : Items {
    constructor(
        session: FirestoreSession,
        auth: FirebaseAuth,
        currentYear: () -> Int = { Year.now(ZoneOffset.UTC).value }, // the rules' request.time.year()
    ) : this(session, auth, currentYear, FirestoreFormerMembers(session, auth))

    constructor(session: FirestoreSession) : this(session, FirebaseAuth.getInstance())

    /** Stubbed till the next commit (test first). */
    override val denials: Flow<ItemDenial> = emptyFlow()

    /** `listId/itemId` of the items last deleted while the copy's `createdAt` was this phone's estimate: add unsent. */
    private val estimated: MutableSet<String> = ConcurrentHashMap.newKeySet()

    override fun open(listId: String): Flow<OpenList> {
        val local = AtomicBoolean() // a list doc snapshot had a write of this phone's unsent (R1-01, S3-01)
        val list =
            listen(
                "open.$listId.list",
                { it.metadata },
                local,
            ) { session.list(listId).addSnapshotListener(INCLUDE, it) }
        val items =
            listen("open.$listId.items", { it.metadata }) { session.items(listId).addSnapshotListener(INCLUDE, it) }
        val anonymised = AtomicBoolean() // once per open, also across a retry
        // A denied listen is unreadable (SYNC-02) unless the list listener saw a write unsent: a create can land after
        // the listens, and after only one of them was denied. The first Open state read from the server, with nothing
        // unsent on the list doc, starts the anonymise of former members on the items the server holds, beside the
        // screen and never awaited: it ends with the collector, and a page it sent stays queued
        // (FirestoreFormerMembers). A state waits for the collector, as combine's did.
        return channelFlow {
            combine(list, items, ::Pair).collect { (doc, snap) ->
                val state = openState(doc, snap)
                val server = !doc.metadata.isFromCache && !doc.metadata.hasPendingWrites() && !snap.metadata.isFromCache
                if (server && state is OpenList.Open && anonymised.compareAndSet(false, true)) {
                    // it catches every Firestore failure; anything else is a bug and fails the screen's flow
                    launch { formerMembers.anonymise(state.list, serverItems(snap)) }
                }
                send(state)
            }
        }.buffer(Channel.RENDEZVOUS)
            .retryWhen { cause, _ -> cause is FirebaseFirestoreException && local.get() && sent() }
            .catch { if (it is FirebaseFirestoreException) emit(OpenList.AccessLost) else throw it }
            .transformWhile {
                emit(it)
                it != OpenList.AccessLost
            }
    }

    /** Whether every queued write was sent; false when a user change failed the wait or the instance was terminated. */
    private suspend fun sent(): Boolean =
        try {
            started { session.firestore().waitForPendingWrites() }.await()
            true
        } catch (expected: FirebaseFirestoreException) {
            false
        }

    /**
     * [register]'s listener as a conflated flow of its latest snapshot, reporting `hasPendingWrites` under [key] (L19).
     * An error, or a registration on the instance a sign-out terminated, ends it with a [FirebaseFirestoreException].
     * [pending] is set once a snapshot of this registration had `hasPendingWrites`, so a later one cannot clear it.
     */
    private fun <S : Any> listen(
        key: String,
        metadata: (S) -> SnapshotMetadata,
        pending: AtomicBoolean = AtomicBoolean(),
        register: (EventListener<S>) -> ListenerRegistration,
    ): Flow<S> =
        callbackFlow {
            pending.set(false)
            val listener =
                EventListener<S> { snap, error ->
                    if (error != null) {
                        close(error)
                    } else if (snap != null) {
                        session.unsent.report(key, metadata(snap).hasPendingWrites().also { if (it) pending.set(true) })
                        trySend(snap)
                    }
                }
            val registration =
                try {
                    register(listener)
                } catch (expected: IllegalStateException) {
                    null
                }
            if (registration == null) close(FirebaseFirestoreException("terminated", Code.ABORTED))
            awaitClose {
                registration?.remove()
                session.unsent.detach(key)
            }
        }.conflate()

    override suspend fun add(
        listId: String,
        fields: ItemFields,
    ): ItemAdd {
        val uid = auth.currentUser?.uid
        val refused = refusal(fields, uid, uid?.let { session.cachedList(listId) })
        if (refused != null || uid == null) return refused ?: ItemAdd.Failed
        val created =
            mapOf(NAME to ListValidation.normalizedItemName(fields.name), HAVE to false, CREATED_BY to uid) +
                (CREATED_AT to NOW) + years(fields.releaseYear, fields.reReleaseYear)
        return try {
            // nothing in here suspends, so the IllegalStateException is never a CancellationException
            val item = session.items(listId).document()
            commit(
                listId,
                checkNotNull(CountedWrites.batch(ItemChange.Create(item.id, false), null)),
                created,
                uid,
                item,
            )
            ItemAdd.Added(item.id)
        } catch (expected: IllegalStateException) {
            ItemAdd.Failed // the instance a sign-out terminated
        }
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

    override suspend fun save(
        listId: String,
        opened: ListItem,
        fields: ItemFields,
        have: Boolean,
    ): ItemSave {
        val uid = auth.currentUser?.uid
        val list = uid?.let { session.cachedList(listId) }
        val name = ListValidation.itemName(fields.name)
        val years = list?.let { ListValidation.years(it.kind, fields.releaseYear, fields.reReleaseYear, currentYear()) }
        val ok = name == null && years == null && list != null
        val item = if (ok) session.cachedItem(listId, opened.id) else null
        return when {
            name != null -> ItemSave.InvalidName(name)
            uid == null || list == null -> ItemSave.Failed
            years != null -> ItemSave.InvalidYears(years)
            item == null -> ItemSave.Removed
            else -> send(listId, ItemSavePlan.of(opened, fields, have), item, fields, uid)
        }
    }

    /**
     * [plan]'s edit as an `update()` of the changed fields only, never `set(merge)`, so an edit of an item deleted
     * meanwhile fails instead of bringing it back (PLAN 3.2); then its flip as M2-06's counted batch of its own,
     * counted on the have of [item], the phone's copy, and not sent when the copy holds it already (PLAN 3.1 Items).
     * Both queued, not awaited.
     */
    private fun send(
        listId: String,
        plan: ItemSavePlan,
        item: ListItem,
        fields: ItemFields,
        uid: String,
    ): ItemSave =
        try {
            // nothing in here suspends, so the IllegalStateException is never a CancellationException
            val ref = session.items(listId).document(item.id)
            if (plan.changed.isNotEmpty()) ref.update(plan.changed.associate { value(it, fields) } + stamp(uid))
            plan.flip?.let { flip ->
                CountedWrites.batch(flip, item.have)?.let { commit(listId, it, mapOf(HAVE to flip.have), uid, ref) }
            }
            ItemSave.Saved
        } catch (expected: IllegalStateException) {
            ItemSave.Failed // the instance a sign-out terminated
        }

    override suspend fun setHave(
        listId: String,
        itemId: String,
        have: Boolean,
    ): ItemTick {
        val uid = auth.currentUser?.uid
        val listed = uid != null && session.cachedList(listId) != null
        val item = if (listed) session.cachedItem(listId, itemId) else null
        val batch = item?.let { CountedWrites.batch(ItemChange.SetHave(it.id, have), it.have) }
        // no batch when the copy holds that have: it would count nothing
        return when {
            uid == null || !listed -> ItemTick.Failed
            item == null -> ItemTick.Removed
            batch == null -> ItemTick.Queued
            else -> queued(ItemTick.Queued, ItemTick.Failed) { commit(listId, batch, mapOf(HAVE to have), uid) }
        }
    }

    override suspend fun delete(
        listId: String,
        itemId: String,
    ): ItemDelete {
        val uid = auth.currentUser?.uid
        val listed = uid != null && session.cachedList(listId) != null
        val doc = if (listed) cached { session.items(listId).document(itemId.ifBlank { UNKNOWN }) } else null
        val item = doc?.let(::item)
        val batch = item?.let { CountedWrites.batch(ItemChange.Delete(it.id), it.have) }
        return when {
            uid == null || !listed -> {
                ItemDelete.Failed
            }

            item == null || batch == null -> {
                ItemDelete.Removed
            }

            else -> {
                queued(ItemDelete.Deleted(item), ItemDelete.Failed) {
                    commit(listId, batch, emptyMap(), uid)
                    val key = "$listId/${item.id}" // noted per delete, so a later delete of a sent add clears it
                    if (doc.getTimestamp(CREATED_AT, NONE) == null) estimated += key else estimated -= key
                }
            }
        }
    }

    override suspend fun undo(
        listId: String,
        deleted: ListItem,
    ): ItemUndo {
        val uid = auth.currentUser?.uid
        val list = if (uid != null && deleted.id.isNotBlank()) session.cachedList(listId) else null
        val back = list != null && session.cachedItem(listId, deleted.id) != null // another phone's Undo, a 2nd tap
        val batch = checkNotNull(CountedWrites.batch(ItemChange.Create(deleted.id, deleted.have), null))
        val stamp = "$listId/${deleted.id}" in estimated // the server's time, as the unsent add's was to be
        val created = if (uid != null && list != null) undone(deleted, uid, list, stamp) else null
        return when {
            uid == null || list == null || created == null -> ItemUndo.Failed
            back -> ItemUndo.Queued
            CountedWrites.isFull(list.itemCount) -> ItemUndo.ListFull
            else -> queued(ItemUndo.Queued, ItemUndo.Failed) { commit(listId, batch, created, uid) }
        }
    }

    /**
     * The item write of [batch] on its item, or [ref], with [fields], stamped by [uid], and, when it counts something,
     * the list's counter update (M2.md L2): the add, a Save's flip, a tick, a delete and an Undo. Queued, not awaited.
     */
    private fun commit(
        listId: String,
        batch: ItemBatch,
        fields: Map<String, Any?>,
        uid: String,
        ref: DocumentReference = session.items(listId).document(batch.change.itemId),
    ) {
        val stamped = fields + stamp(uid)
        val write = session.firestore().batch()
        when (batch.write) {
            ItemWrite.Create -> write.set(ref, stamped)
            ItemWrite.Update -> write.update(ref, stamped)
            ItemWrite.Delete -> write.delete(ref)
        }
        batch.countedItem?.let { counted ->
            val counts =
                listOf("itemCount" to batch.itemCountDelta, "haveCount" to batch.haveCountDelta)
                    .filter { it.second != 0 }
                    .associate { (key, delta) -> key to FieldValue.increment(delta.toLong()) }
            write.update(session.list(listId), counts + mapOf("countedItem" to counted, UPDATED_AT to NOW))
        }
        write.commit()
    }

    private companion object {
        val INCLUDE = MetadataChanges.INCLUDE
    }
}

private const val UNKNOWN = "unknown"

internal fun FirestoreSession.list(listId: String) =
    firestore().collection("lists").document(
        listId.ifBlank {
            UNKNOWN
        },
    )

private fun FirestoreSession.items(listId: String) = list(listId).collection("items")

/** The open list in the phone's copy, which its listener keeps; null when it is not there or being deleted. */
private suspend fun FirestoreSession.cachedList(listId: String): TallyList? =
    cached { list(listId) }?.let(ListDocs::toList)?.takeUnless(TallyList::deleting)

/** [itemId] in the phone's copy of the open list; null when the copy does not hold it. */
private suspend fun FirestoreSession.cachedItem(
    listId: String,
    itemId: String,
): ListItem? = cached { items(listId).document(itemId.ifBlank { UNKNOWN }) }?.let(::item)

/**
 * [ok] once [write] queued its batch, [failed] when it threw on the instance a sign-out terminated. Nothing in [write]
 * suspends, so the IllegalStateException is never a CancellationException.
 */
private inline fun <R> queued(
    ok: R,
    failed: R,
    write: () -> Unit,
): R =
    try {
        write()
        ok
    } catch (expected: IllegalStateException) {
        failed
    }

/**
 * [deleted] as [uid]'s Undo creates it again on [list] (PLAN 3.2): its fields, have, createdAt (OQ-37) and adder. With
 * [stamp], createdAt is the server's time: the copy held only this phone's estimate, which a clock ahead of the server
 * would make later than the rules' `request.time`.
 */
private fun undone(
    deleted: ListItem,
    uid: String,
    list: TallyList,
    stamp: Boolean,
): Map<String, Any?> =
    mapOf(NAME to deleted.name, HAVE to deleted.have, CREATED_BY to UndoAdder.of(deleted.createdBy, uid, list)) +
        (CREATED_AT to if (stamp) NOW else deleted.createdAt.let { Timestamp(it.epochSecond, it.nano) }) +
        years(deleted.releaseYear, deleted.reReleaseYear)

/** The years an item create sets: only those that are set (OQ-19). */
private fun years(
    release: Int?,
    reRelease: Int?,
) = listOfNotNull(release?.let { RELEASE to it }, reRelease?.let { RE_RELEASE to it })

private const val NAME = "name"
private const val HAVE = "have"
private const val RELEASE = "releaseYear"
private const val RE_RELEASE = "reReleaseYear"
private const val CREATED_BY = "createdBy"
private const val CREATED_AT = "createdAt"
private const val UPDATED_AT = "updatedAt"
private val NOW: FieldValue = FieldValue.serverTimestamp()

private suspend fun cached(ref: () -> DocumentReference): DocumentSnapshot? =
    try {
        started { ref().get(Source.CACHE) }.await().takeIf { it.exists() }
    } catch (expected: FirebaseFirestoreException) {
        null // not in the copy, or the instance was terminated
    }

private fun stamp(uid: String) = mapOf(UPDATED_AT to NOW, "updatedBy" to uid)

/** A changed field's new value; a cleared year is removed. */
private fun value(
    field: ItemField,
    fields: ItemFields,
): Pair<String, Any> =
    when (field) {
        ItemField.Name -> NAME to ListValidation.normalizedItemName(fields.name)
        ItemField.ReleaseYear -> RELEASE to (fields.releaseYear ?: FieldValue.delete())
        ItemField.ReReleaseYear -> RE_RELEASE to (fields.reReleaseYear ?: FieldValue.delete())
    }

internal fun item(doc: DocumentSnapshot): ListItem? =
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
