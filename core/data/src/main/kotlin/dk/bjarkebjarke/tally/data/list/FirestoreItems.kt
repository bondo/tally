package dk.bjarkebjarke.tally.data.list

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.EventListener
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.ListenSource
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.QuerySnapshot
import com.google.firebase.firestore.SnapshotMetadata
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.household.lostHousehold
import dk.bjarkebjarke.tally.data.household.started
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.data.session.NoRoomException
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
import dk.bjarkebjarke.tally.domain.list.KeptLists
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.OpenList
import dk.bjarkebjarke.tally.domain.list.StepWaits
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
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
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
 * shared list two on its household ([lostHousehold], M2-225), removed at once; on a full phone each waits for room;
 * each of the first two reports its `hasPendingWrites` to the session as the overview's do
 * (M2.md L19), under a name of its own per list. Writes are queued and not awaited, as in [FirestoreLists]: an add is
 * M2-06's counted batch, which the open list's copy of the list doc plans (its `itemCount` for the cap of L8); a Save
 * is M2-19.1's split of [ItemSavePlan] on the open list's copy of the item; an Undo is a counted create of the deleted
 * item (M2-20.3). Per-process state: a delete notes an unsent add's estimated `createdAt`, which only an Undo through
 * the same instance reads, so it is bound `@Singleton` (the app's ListModule and its test module, M2-31.1) and a delete
 * and its Undo go through one instance. An editable open list's first state read from the server runs the lazy
 * anonymise of former members, also once it is left ([FormerMemberPasses], M2-385). Every item write goes through
 * [ItemCommits], which classifies a denied one and resends, drops or tells of it ([denials], M2-20.2, M2-20.2.1); an
 * Undo that finds the item this phone removed in the copy goes by the server ([CountedWrites.undo], M2-379); a
 * Save of an item no longer there is told of there too (M2-128.3). Each write is noted for Undo and Redo ([steps],
 * M3-04.4), and is known there from before its first read of the copy ([StepWaits.making], M2-321.1.1): so each runs
 * through here to [SentItems]. An add and a Save on a new list the server refused are planned on what is kept of it
 * (M2-128.4.2.2.5, [KeptLists]).
 */
class FirestoreItems private constructor(
    private val sent: SentItems,
) : Items by sent {
    internal constructor(
        session: FirestoreSession,
        auth: FirebaseAuth,
        currentYear: () -> Int,
        formerMembers: FirestoreFormerMembers, // the tests' seam
        seams: CommitSeams = CommitSeams(), // the tests' seams
        classified: (DeniedWrite) -> Unit = {}, // the tests' seam
    ) : this(SentItems(session, auth, currentYear, formerMembers, ItemCommits(session, auth, classified, seams)))

    constructor(
        session: FirestoreSession,
        auth: FirebaseAuth,
        currentYear: () -> Int = { Year.now(ZoneOffset.UTC).value }, // the rules' request.time.year()
    ) : this(session, auth, currentYear, FirestoreFormerMembers(session, auth))

    constructor(session: FirestoreSession) : this(session, FirebaseAuth.getInstance())

    override suspend fun add(
        listId: String,
        fields: ItemFields,
        have: Boolean,
    ): ItemAdd = sent.noted.making(listId) { sent.add(listId, fields, have) }

    override suspend fun save(
        listId: String,
        opened: ListItem,
        fields: ItemFields,
        have: Boolean,
    ): ItemSave = sent.noted.making(listId) { sent.save(listId, opened, fields, have) }

    override suspend fun setHave(
        listId: String,
        itemId: String,
        have: Boolean,
    ): ItemTick = sent.noted.making(listId) { sent.setHave(listId, itemId, have) }

    override suspend fun delete(
        listId: String,
        itemId: String,
    ): ItemDelete = sent.noted.making(listId) { sent.delete(listId, itemId) }

    override suspend fun undo(
        listId: String,
        deleted: ListItem,
    ): ItemUndo = sent.noted.making(listId) { sent.undo(listId, deleted) }
}

/** What [FirestoreItems] does, but for telling the history of a list that a change of it has begun. */
internal class SentItems(
    private val session: FirestoreSession,
    private val auth: FirebaseAuth,
    private val currentYear: () -> Int,
    private val formerMembers: FirestoreFormerMembers,
    private val commits: ItemCommits,
) : Items {
    val noted = FirestoreItemSteps(session, auth, commits)

    override val steps: ItemSteps = noted

    override val denials: Flow<ItemDenial> = session.told.asSharedFlow()

    /** `listId/itemId` of the items last deleted while the copy's `createdAt` was this phone's estimate: add unsent. */
    private val estimated: MutableSet<String> = ConcurrentHashMap.newKeySet()

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun open(listId: String): Flow<OpenList> {
        val local = UnsentSince(listId) // of the list doc's snapshots, which had a write of this phone's (R1-01, S3-01)
        val list =
            session.followed(listKey(listId), document { session.list(listId) }, local, local::seen)
        val items = session.followed(itemsKey(listId), itemsOf(listId), local)
        val anonymised = AtomicBoolean() // once per open, also across a retry
        // A denied listen is unreadable (SYNC-02) unless the list listener saw a write unsent: a create can land after
        // the listens, and after only one of them was denied. The first editable Open state read from the server, with
        // nothing unsent on the list doc, starts the anonymise of former members on the items the server holds, in the
        // session's scope and never awaited: it goes on when the collector stops (FormerMemberPasses). A state waits
        // for the collector, as combine's did.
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
            val read = itemsRead()
            try {
                combine(list, items, creates, ::Triple).collect { (doc, snap) ->
                    val state = openState(doc, snap, read::of)
                    val fromServer = (state as? OpenList.Open)?.list.takeUnless { doc.metadata.isFromCache }
                    household.value = fromServer?.readThrough(uid)
                    val server = asOnServer(doc, snap) // also of a read-only list, for what is kept of it
                    // nothing is written to a list that is read-only for this version (LIST-01.8, M2-377)
                    val writable = server && state is OpenList.Open && state.list.editable
                    if (writable && anonymised.compareAndSet(false, true)) {
                        // it catches every Firestore failure; anything else is a bug and ends the app
                        val held = serverItems(snap)
                        val db = doc.reference.firestore
                        session.formerMembers.start(listId) { formerMembers.anonymise(state.list, held, db) }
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

    private fun itemsOf(listId: String) =
        Followed(QuerySnapshot::getMetadata, { session.items(listId).get(Source.CACHE) }) { source, listener ->
            val all = session.items(listId)
            // the copy's limit, which no list reaches, makes it a query of its own, as [listenTo]'s
            val query = if (source == ListenSource.CACHE) all.limit(Int.MAX_VALUE.toLong()) else all
            query.addSnapshotListener(listenOptions(source)) { snap, error ->
                snap?.let { noted.seen(listId, it) } // here, as a slow collector does not get every snapshot
                listener.onEvent(snap, error)
            }
        }

    override suspend fun add(
        listId: String,
        fields: ItemFields,
        have: Boolean,
    ): ItemAdd {
        val uid = auth.currentUser?.uid
        val refused = refusal(fields, uid, uid?.let { session.openList(listId) })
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
        } catch (expected: NoRoomException) {
            ItemAdd.NoRoom
        } catch (expected: IllegalStateException) {
            ItemAdd.Failed // the instance a sign-out terminated
        }
    }

    /** Why [fields] cannot be added: the name first, then no [openList], the years, the cap of M2.md L8. */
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
        val list = uid?.let { session.openList(listId) }
        val name = ListValidation.itemName(fields.name)
        val years = list?.let { ListValidation.years(it.kind, fields.releaseYear, fields.reReleaseYear, currentYear()) }
        val ok = name == null && years == null && list != null
        val on = if (ok) session.plannedOn(listId, opened.id) else null
        return when {
            name != null -> ItemSave.InvalidName(name)
            uid == null || list == null -> ItemSave.Failed
            !list.editable -> ItemSave.ReadOnly
            years != null -> ItemSave.InvalidYears(years)
            on == null -> removed(listId, opened)
            else -> send(listId, ItemSavePlan.of(opened, fields, have), on, edit(opened, fields), uid)
        }
    }

    /**
     * The Save of [opened], which the copy did not answer: [ItemSave.Removed], told of on [denials], while the copy
     * still answers the list, or it is kept; else a sign-out terminated the instance between the two reads, which
     * removed no item. Accepted (M2-213.4): nothing was sent, so it is not on the record, and the next start does not
     * tell of it if the app ends before that message was shown.
     */
    private suspend fun removed(
        listId: String,
        opened: ListItem,
    ): ItemSave {
        if (session.openList(listId) == null) return ItemSave.Failed
        session.told.tryEmit(ItemDenial.gone(listId, opened))
        return ItemSave.Removed
    }

    /**
     * [plan]'s edit as an `update()` of the changed fields only, never `set(merge)`, so an edit of an item deleted
     * meanwhile fails instead of bringing it back (PLAN 3.2); then its [flip], again on the copy as it is now when that
     * only numbered it: an older change held here may have been sent just before. Queued or held, not awaited.
     */
    private suspend fun send(
        listId: String,
        plan: ItemSavePlan,
        on: PlannedOn,
        made: HistoryChange.Edit,
        uid: String,
    ): ItemSave {
        var copied = false
        val saved =
            queued(ItemSave.Saved, ItemSave.Failed) {
                if (plan.changed.isNotEmpty()) {
                    val edit =
                        checkNotNull(CountedWrites.batch(ItemChange.Edit(on.item.id, plan.changed), on.item.have))
                    val change = Made(on.item, made, on.doc?.let(ListDocs::written)).apply { planned = on.planned }
                    noted.commit(listId, edit, ItemPayloads.edit(plan.changed, made.after), uid, change)
                }
                copied = plan.flip?.let { flip(listId, it, on, uid) } == Planned.Copied
            }
        val now = if (copied) session.plannedOn(listId, on.item.id) else null
        if (now == null || now.item.have == plan.flip?.have) return saved
        return send(listId, plan.copy(changed = emptySet()), now, made, uid)
    }

    /**
     * [flip] as M2-06's counted batch of its own, on the have of its item [on]. Not sent when the copy holds it already
     * (PLAN 3.1 Items): then nothing (null), unless the item is kept with the other have (M2-128.4.2.2.6). An older
     * change of this phone may undo it then: the copy is so only by a write of the item on its way, or without an older
     * tick behind one, so it is sent behind that write, which the server may refuse (R1-03 of #1754); or one is held
     * here, so it is only numbered ([Planned.Copied]).
     */
    private fun flip(
        listId: String,
        flip: ItemChange.SetHave,
        on: PlannedOn,
        uid: String,
    ): Planned? {
        val planned =
            when {
                on.item.have != flip.have -> on.planned
                on.shown.have == flip.have -> return null
                on.doc?.metadata?.hasPendingWrites() == true -> Planned.Copy
                else -> Planned.Copied
            }
        val batch = checkNotNull(CountedWrites.batch(flip, !flip.have))
        val made = Made(on.item, HistoryChange.SetHave(flip.have)).also { it.planned = planned }
        noted.commit(listId, batch, ItemPayloads.have(flip.have), uid, made)
        return planned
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
                val kept =
                    session.keptLists.kept.value[listId]
                        ?.items
                        ?.find { it.id == item.id }
                // of a refused list as it is kept: the copy may lack a tick or name held here
                val deleted = kept?.copy(createdAt = item.createdAt) ?: item
                queued(ItemDelete.Deleted(deleted), ItemDelete.Failed) {
                    val addedAt = addedAt(doc)
                    val removal = HistoryChange.Remove(deleted.kept(addedAt), mine = item.createdBy == uid)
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
        val back = list != null && session.cachedItem(listId, deleted.id) != null // another phone's Undo, a 2nd tap
        val batch = checkNotNull(CountedWrites.batch(ItemChange.Create(deleted.id, deleted.have), null))
        val stamp = "$listId/${deleted.id}" in estimated // the server's time, as the unsent add's was to be
        val created = if (uid != null && list != null) undone(deleted, uid, list, stamp) else null
        val removal = session.histories.of(uid, listId)?.removal(deleted.id) // null: not noted, or refused for good
        val full = list != null && CountedWrites.isFull(list.itemCount)
        val removed = commits.record.removed(listId, deleted.id)
        val start = CountedWrites.undo(back, undone = removal?.last?.undoes != null, removed, full)
        return when {
            uid == null || list == null || created == null -> {
                ItemUndo.Failed
            }

            !list.editable -> {
                ItemUndo.ReadOnly
            }

            start == UndoStart.Nothing -> {
                ItemUndo.Queued
            }

            start == UndoStart.Full -> {
                ItemUndo.ListFull
            }

            else -> {
                queued(ItemUndo.Queued, ItemUndo.Failed) {
                    val add = HistoryChange.Add(deleted.kept(deleted.createdAt.takeUnless { stamp }))
                    val unsure = start == UndoStart.Check
                    // an Undo that is checked itself is an add of its own: what it finds is not known yet (M2-379.1)
                    val made = Made(null, add, undoes = removal?.id.takeUnless { unsure })
                    made.unsure = unsure
                    noted.commit(listId, batch, created, uid, made)
                }
            }
        }
    }
}

internal const val UNKNOWN = "unknown"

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
internal suspend fun FirestoreSession.cachedItem(
    listId: String,
    itemId: String,
): ListItem? = cached { items(listId).document(itemId.ifBlank { UNKNOWN }) }?.let(::item)

/**
 * [ok] once [write] queued its batch, [failed] when it threw on the instance a sign-out terminated or on a full phone
 * ([FirestoreItemSteps.commit]). Nothing in [write] suspends, so the IllegalStateException is never a
 * CancellationException.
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

/** The doc [ref] gives as the phone holds it, pending writes too; null when it holds none. */
internal suspend fun cached(ref: () -> DocumentReference): DocumentSnapshot? =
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
