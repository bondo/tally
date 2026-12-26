package dk.bjarkebjarke.tally.data.list

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.EventListener
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code
import com.google.firebase.firestore.ListenSource
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.QuerySnapshot
import com.google.firebase.firestore.SnapshotMetadata
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.household.lostHousehold
import dk.bjarkebjarke.tally.data.household.started
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.data.session.reportedSnapshots
import dk.bjarkebjarke.tally.data.shape.ItemPayloads
import dk.bjarkebjarke.tally.data.shape.NewItem
import dk.bjarkebjarke.tally.data.shape.Sentinel
import dk.bjarkebjarke.tally.domain.ListValidation
import dk.bjarkebjarke.tally.domain.list.CountedWrites
import dk.bjarkebjarke.tally.domain.list.DeniedWrite
import dk.bjarkebjarke.tally.domain.list.HistoryChange
import dk.bjarkebjarke.tally.domain.list.ItemAdd
import dk.bjarkebjarke.tally.domain.list.ItemChange
import dk.bjarkebjarke.tally.domain.list.ItemDelete
import dk.bjarkebjarke.tally.domain.list.ItemDenial
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemSave
import dk.bjarkebjarke.tally.domain.list.ItemSavePlan
import dk.bjarkebjarke.tally.domain.list.ItemSteps
import dk.bjarkebjarke.tally.domain.list.ItemTick
import dk.bjarkebjarke.tally.domain.list.ItemUndo
import dk.bjarkebjarke.tally.domain.list.ItemValues
import dk.bjarkebjarke.tally.domain.list.Items
import dk.bjarkebjarke.tally.domain.list.ListDenial
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.OpenList
import dk.bjarkebjarke.tally.domain.list.TallyList
import dk.bjarkebjarke.tally.domain.list.UndoAdder
import dk.bjarkebjarke.tally.domain.list.UndoStart
import dk.bjarkebjarke.tally.domain.list.fields
import dk.bjarkebjarke.tally.domain.list.kept
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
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
 * items, removed when the collector stops and the server has answered ([UnansweredListens]), and for someone else's
 * shared list two on its household ([lostHousehold], M2-225), removed at once;
 * each of the first two reports its `hasPendingWrites` to the session as the overview's do
 * (M2.md L19), under a name of its own per list. Writes are queued and not awaited, as in [FirestoreLists]: an add is
 * M2-06's counted batch, which the open list's copy of the list doc plans (its `itemCount` for the cap of L8); a Save
 * is M2-19.1's split of [ItemSavePlan] on the open list's copy of the item; an Undo is a counted create of the deleted
 * item (M2-20.3). Per-process state: a delete notes an unsent add's estimated `createdAt`, which only an Undo through
 * the same instance reads, so it is bound `@Singleton` (the app's ListModule and its test module, M2-31.1) and a delete
 * and its Undo go through one instance. An editable open list's first state read from the server runs the lazy
 * anonymise of former members beside the screen ([FirestoreFormerMembers], M2-25.2). Every item write goes through
 * [ItemCommits], which classifies a denied one and resends, drops or tells of it ([denials], M2-20.2, M2-20.2.1); an
 * Undo that finds its item in the copy after a refused removal goes by the server ([CountedWrites.undo], M2-379); a
 * Save of an item no longer there is told of there too (M2-128.3). Each write is noted for Undo and Redo ([steps],
 * M3-04.4).
 */
class FirestoreItems internal constructor(
    private val session: FirestoreSession,
    private val auth: FirebaseAuth,
    private val currentYear: () -> Int,
    private val formerMembers: FirestoreFormerMembers, // the tests' seam
    seams: CommitSeams = CommitSeams(), // the tests' seams
    classified: (DeniedWrite) -> Unit = {}, // the tests' seam
) : Items {
    constructor(
        session: FirestoreSession,
        auth: FirebaseAuth,
        currentYear: () -> Int = { Year.now(ZoneOffset.UTC).value }, // the rules' request.time.year()
    ) : this(session, auth, currentYear, FirestoreFormerMembers(session, auth))

    constructor(session: FirestoreSession) : this(session, FirebaseAuth.getInstance())

    private val commits = ItemCommits(session, auth, classified, seams)
    private val noted = FirestoreItemSteps(session, auth, commits)

    override val steps: ItemSteps = noted

    override val denials: Flow<ItemDenial> = session.told.asSharedFlow()

    /** `listId/itemId` of the items last deleted while the copy's `createdAt` was this phone's estimate: add unsent. */
    private val estimated: MutableSet<String> = ConcurrentHashMap.newKeySet()

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun open(listId: String): Flow<OpenList> {
        val local = UnsentSince(listId) // of the list doc's snapshots, which had a write of this phone's (R1-01, S3-01)
        val list =
            followed(listKey(listId), DocumentSnapshot::getMetadata, local, local::seen) { source, listener ->
                listenTo(session.list(listId), source, listener)
            }
        val items =
            followed(itemsKey(listId), QuerySnapshot::getMetadata, local) { source, listener ->
                val all = session.items(listId)
                // the copy's limit, which no list reaches, makes it a query of its own, as [listenTo]'s
                val query = if (source == ListenSource.CACHE) all.limit(Int.MAX_VALUE.toLong()) else all
                query.addSnapshotListener(listenOptions(source)) { snap, error ->
                    snap?.let { noted.seen(listId, it) } // here, as a slow collector does not get every snapshot
                    listener.onEvent(snap, error)
                }
            }
        val anonymised = AtomicBoolean() // once per open, also across a retry
        // A denied listen is unreadable (SYNC-02) unless the list listener saw a write unsent: a create can land after
        // the listens, and after only one of them was denied. The first editable Open state read from the server, with
        // nothing unsent on the list doc, starts the anonymise of former members on the items the server holds, beside
        // the screen and never awaited: it ends with the collector, and a page it sent stays queued
        // (FirestoreFormerMembers). A state waits for the collector, as combine's did.
        // Someone else's list is lost with its household, which the list doc does not tell (M2-225). Only the server's
        // list doc names that household: the phone's copy may name one the list has since left. The denials of the
        // list's own listeners may be on their way then, so those stay till denied ([UnansweredListens.suspect]). A
        // denial is caught in here: past the channel, one that comes while the collector takes a state would reach
        // the collector.
        // A list the server refused when it was made stays open till that create is answered for good (M2-128.4.2),
        // though its listens are denied and it is gone from the phone's copy ([shownState], [emitTillCreated]).
        return channelFlow {
            val creates = session.deniedLists.creates
            val uid = auth.currentUser?.uid.orEmpty()
            noted.begin(listId)
            val household = MutableStateFlow<String?>(null)
            launch {
                household
                    .flatMapLatest { it?.let { id -> session.lostHousehold(id, uid) } ?: emptyFlow() }
                    .collect {
                        session.unanswered.suspect(listId)
                        send(OpenList.AccessLost)
                    }
            }
            try {
                combine(list, items, creates, ::Triple).collect { (doc, snap) ->
                    val state = openState(doc, snap)
                    val read = (state as? OpenList.Open)?.list.takeUnless { doc.metadata.isFromCache }
                    household.value = read?.readThrough(uid)
                    val server = asOnServer(doc, snap) // also of a read-only list, for what is kept of it
                    // nothing is written to a list that is read-only for this version (LIST-01.8, M2-377)
                    val writable = server && state is OpenList.Open && state.list.editable
                    if (writable && anonymised.compareAndSet(false, true)) {
                        // it catches every Firestore failure; anything else is a bug and fails the screen's flow
                        launch { formerMembers.anonymise(state.list, serverItems(snap)) }
                    }
                    // the create as it stands now: a denial is noted before the snapshots without the list come
                    shownState(session.seen(listId, state, snap, server, commits.waiting), state)?.let { send(it) }
                }
            } catch (expected: FirebaseFirestoreException) {
                session.keptLists.gone(listId)
                send(shownState(creates.value[listId], OpenList.AccessLost) ?: OpenList.AccessLost)
            }
        }.buffer(Channel.RENDEZVOUS)
            .transformWhile {
                emit(it)
                it != OpenList.AccessLost && it != OpenList.NeverSaved
            }
    }

    /**
     * [register]'s listener on the server, again after a denial while [local] had a write unsent since it began; until
     * the queued writes are sent it shows the phone's own copy (#790 R2-04), and so till a denied create of the list is
     * answered for good (M2-128.4.2). [report] gets each `hasPendingWrites`.
     *
     * The open list's other listener stays registered meanwhile (M2-176, #1264): the Firestore client (27.2.0) does not
     * count the denial of a listen removed before it came as its answer, takes the server's snapshot for that answer
     * when the query is listened to again, and drops it, so the list stays empty. So [UnansweredListens] keeps the
     * listener a collector leaves till its answer (M2-176.1). A denial that may answer such a listen from before this
     * one says nothing of the list now: the listener asks again.
     */
    private fun <S : Any> followed(
        key: String,
        metadata: (S) -> SnapshotMetadata,
        local: UnsentSince,
        report: (Boolean) -> Unit = {},
        register: (ListenSource, EventListener<S>) -> ListenerRegistration,
    ): Flow<S> =
        flow {
            var mark = 0
            var joined = false
            val server =
                session.reportedSnapshots(key, metadata, report) {
                    report(false) // a new listener of the list doc tells by its first snapshot, at once
                    mark = local.mark()
                    joined = session.unanswered.on(key)
                    session.unanswered.register(key, { snap -> metadata(snap).isFromCache }, it) { listener ->
                        register(ListenSource.DEFAULT, listener)
                    }
                }
            val copy = session.reportedSnapshots(key, metadata, report) { register(ListenSource.CACHE, it) }
            emitAll(
                server.retryWhen { cause, _ ->
                    when {
                        cause !is FirebaseFirestoreException -> false
                        joined && cause.code == Code.PERMISSION_DENIED -> true
                        local.since(mark) -> emitUntil(copy, session::awaitPendingWrites)
                        else -> emitTillCreated(local.listId, session.deniedLists.creates, copy)
                    }
                },
            )
        }

    override suspend fun add(
        listId: String,
        fields: ItemFields,
        have: Boolean,
    ): ItemAdd {
        val uid = auth.currentUser?.uid
        val refused = refusal(fields, uid, uid?.let { session.cachedList(listId) })
        if (refused != null || uid == null) return refused ?: ItemAdd.Failed
        val created =
            ItemPayloads.item(
                NewItem(
                    ListValidation.normalizedItemName(fields.name),
                    have,
                    uid,
                    Sentinel.ServerTimestamp,
                    fields.releaseYear,
                    fields.reReleaseYear,
                ),
            )
        return try {
            // nothing in here suspends, so the IllegalStateException is never a CancellationException
            val item = session.items(listId).document()
            val stored = fields.copy(name = ListValidation.normalizedItemName(fields.name))
            noted.commit(
                listId,
                checkNotNull(CountedWrites.batch(ItemChange.Create(item.id, have), null)),
                created,
                uid,
                Made(null, HistoryChange.Add(ItemValues(stored, have, null))),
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
            !list.editable -> ItemAdd.ReadOnly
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
        val doc = if (ok) cached { session.items(listId).document(opened.id.ifBlank { UNKNOWN }) } else null
        val item = doc?.let(::item)
        val plan = ItemSavePlan.of(opened, fields, have)
        return when {
            name != null -> ItemSave.InvalidName(name)
            uid == null -> ItemSave.Failed
            list == null -> ItemSave.Failed.also { toldAsRefused(listId, opened, plan) }
            !list.editable -> ItemSave.ReadOnly
            years != null -> ItemSave.InvalidYears(years)
            item == null -> removed(listId, opened, plan)
            else -> send(listId, plan, doc, edit(opened, fields), uid)
        }
    }

    /**
     * The Save of [opened], which the copy did not answer: [ItemSave.Removed], told of on [denials], while the copy
     * still answers the list; else a sign-out terminated the instance between the two reads, which removed no item.
     * Nor is an item the server refused removed ([toldAsRefused]).
     */
    private suspend fun removed(
        listId: String,
        opened: ListItem,
        plan: ItemSavePlan,
    ): ItemSave {
        if (toldAsRefused(listId, opened, plan) || session.cachedList(listId) == null) return ItemSave.Failed
        session.told.tryEmit(ItemDenial.gone(listId, opened))
        return ItemSave.Removed
    }

    /**
     * Whether [opened] is not in the copy as the server refused its new list, which is sent again, the item after it
     * (M2-128.4.2): its Save is lost, and what [plan] changes is told of as not saved (R1-02 of #1502).
     */
    private fun toldAsRefused(
        listId: String,
        opened: ListItem,
        plan: ItemSavePlan,
    ): Boolean {
        val refused = session.deniedLists.creates.value[listId] == ListDenial.Held
        if (refused && (plan.changed.isNotEmpty() || plan.flip != null)) {
            session.told.tryEmit(ItemDenial(listId, opened.id, DeniedWrite.Rejected))
        }
        return refused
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
        doc: DocumentSnapshot,
        made: HistoryChange.Edit,
        uid: String,
    ): ItemSave =
        try {
            val item = checkNotNull(item(doc))
            val was = ListDocs.written(doc)
            // nothing in here suspends, so the IllegalStateException is never a CancellationException
            val edit =
                CountedWrites
                    .batch(
                        ItemChange.Edit(item.id, plan.changed),
                        item.have,
                    ).takeIf { plan.changed.isNotEmpty() }
            edit?.let {
                noted.commit(listId, it, ItemPayloads.edit(plan.changed, made.after), uid, Made(item, made, was))
            }
            plan.flip?.let { flip ->
                CountedWrites
                    .batch(
                        flip,
                        item.have,
                    )?.let {
                        val ticked = Made(item, HistoryChange.SetHave(flip.have))
                        noted.commit(listId, it, ItemPayloads.have(flip.have), uid, ticked)
                    }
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
        val list = uid?.let { session.cachedList(listId) }
        val item = if (list?.editable == true) session.cachedItem(listId, itemId) else null
        val batch = item?.let { CountedWrites.batch(ItemChange.SetHave(it.id, have), it.have) }
        // no batch when the copy holds that have: it would count nothing
        return when {
            uid == null || list == null -> {
                ItemTick.Failed
            }

            !list.editable -> {
                ItemTick.ReadOnly
            }

            item == null -> {
                ItemTick.Removed
            }

            batch == null -> {
                ItemTick.Queued
            }

            else -> {
                queued(
                    ItemTick.Queued,
                    ItemTick.Failed,
                ) { noted.commit(listId, batch, ItemPayloads.have(have), uid, Made(item, HistoryChange.SetHave(have))) }
            }
        }
    }

    override suspend fun delete(
        listId: String,
        itemId: String,
    ): ItemDelete {
        val uid = auth.currentUser?.uid
        val list = uid?.let { session.cachedList(listId) }
        val doc =
            if (list?.editable == true) cached { session.items(listId).document(itemId.ifBlank { UNKNOWN }) } else null
        val item = doc?.let(::item)
        val batch = item?.let { CountedWrites.batch(ItemChange.Delete(it.id), it.have) }
        return when {
            uid == null || list == null -> {
                ItemDelete.Failed
            }

            !list.editable -> {
                ItemDelete.ReadOnly
            }

            item == null || batch == null -> {
                ItemDelete.Removed
            }

            else -> {
                queued(ItemDelete.Deleted(item), ItemDelete.Failed) {
                    val addedAt = addedAt(doc)
                    val removal = HistoryChange.Remove(item.kept(addedAt), mine = item.createdBy == uid)
                    noted.commit(listId, batch, emptyMap(), uid, Made(item, removal))
                    val key = "$listId/${item.id}" // noted per delete, so a later delete of a sent add clears it
                    if (addedAt == null) estimated += key else estimated -= key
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
        val back = session.cachedItem(listId, deleted.id) != null // another phone's Undo, a 2nd tap
        val batch = checkNotNull(CountedWrites.batch(ItemChange.Create(deleted.id, deleted.have), null))
        val stamp = "$listId/${deleted.id}" in estimated // the server's time, as the unsent add's was to be
        val created = if (uid != null && list != null) undone(deleted, uid, list, stamp) else null
        val removal = session.histories.of(uid, listId)?.removal(deleted.id) // null: not noted, or refused
        val removed = commits.record.removed(listId, deleted.id)
        val full = list != null && CountedWrites.isFull(list.itemCount)
        val start = CountedWrites.undo(back, undone = removal?.last?.undoes != null, removed, full)
        return when {
            uid == null || list == null || created == null -> {
                ItemUndo.Failed
            }

            !list.editable -> {
                ItemUndo.ReadOnly
            }

            start == UndoStart.Nothing -> {
                if (removed) commits.record.note(listId, batch.change) // a refused delete is then not sent again
                ItemUndo.Queued
            }

            start == UndoStart.Full -> {
                ItemUndo.ListFull
            }

            else -> {
                queued(ItemUndo.Queued, ItemUndo.Failed) {
                    val add = HistoryChange.Add(deleted.kept(deleted.createdAt.takeUnless { stamp }))
                    val made = Made(null, add, undoes = removal?.id)
                    made.unsure = start == UndoStart.Check
                    noted.commit(listId, batch, created, uid, made)
                }
            }
        }
    }
}

private const val UNKNOWN = "unknown"

/** Whether an open list's [doc] and [snap] were read from the server, with nothing unsent on the list doc. */
private fun asOnServer(
    doc: DocumentSnapshot,
    snap: QuerySnapshot,
): Boolean = !doc.metadata.isFromCache && !doc.metadata.hasPendingWrites() && !snap.metadata.isFromCache

internal fun FirestoreSession.list(listId: String) =
    firestore().collection("lists").document(
        listId.ifBlank {
            UNKNOWN
        },
    )

internal fun FirestoreSession.items(listId: String) = list(listId).collection("items")

/** The open list in the phone's copy, which its listener keeps; null when it is not there or being deleted. */
internal suspend fun FirestoreSession.cachedList(listId: String): TallyList? =
    cached { list(listId) }?.let(ListDocs::toList)?.takeUnless(TallyList::deleting)

/** What [ItemSavePlan] finds changed from [opened], the item as the sheet opened it, with the values stored. */
private fun edit(
    opened: ListItem,
    fields: ItemFields,
) = HistoryChange.Edit(opened.fields, fields.copy(name = ListValidation.normalizedItemName(fields.name)))

/** [itemId] in the phone's copy of the open list; null when the copy does not hold it. */
private suspend fun FirestoreSession.cachedItem(
    listId: String,
    itemId: String,
): ListItem? = cached { items(listId).document(itemId.ifBlank { UNKNOWN }) }?.let(::item)

/**
 * [ok] once [write] queued its batch, [failed] when it threw on the instance a sign-out terminated. Nothing in [write]
 * suspends, so the IllegalStateException is never a CancellationException.
 */
internal inline fun <R> queued(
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
    ItemPayloads.item(
        NewItem(
            deleted.name,
            deleted.have,
            UndoAdder.of(deleted.createdBy, uid, list),
            if (stamp) Sentinel.ServerTimestamp else deleted.createdAt,
            deleted.releaseYear,
            deleted.reReleaseYear,
        ),
    )

private const val NAME = "name"
internal const val CREATED_AT = "createdAt"
internal const val HAVE = "have"
private const val RELEASE = "releaseYear"
private const val RE_RELEASE = "reReleaseYear"
internal const val CREATED_BY = "createdBy"
internal const val UPDATED_AT = "updatedAt"

private suspend fun cached(ref: () -> DocumentReference): DocumentSnapshot? =
    try {
        started { ref().get(Source.CACHE) }.await().takeIf { it.exists() }
    } catch (expected: FirebaseFirestoreException) {
        null // not in the copy, or the instance was terminated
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
