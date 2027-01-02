package dk.bjarkebjarke.tally.openlist

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dk.bjarkebjarke.tally.AppDispatchers
import dk.bjarkebjarke.tally.domain.household.CurrentMembership
import dk.bjarkebjarke.tally.domain.household.HouseholdDetails
import dk.bjarkebjarke.tally.domain.household.HouseholdState
import dk.bjarkebjarke.tally.domain.list.ArchivedLists
import dk.bjarkebjarke.tally.domain.list.Archiving
import dk.bjarkebjarke.tally.domain.list.DeniedWrite
import dk.bjarkebjarke.tally.domain.list.HandMove
import dk.bjarkebjarke.tally.domain.list.HistoryChange
import dk.bjarkebjarke.tally.domain.list.ItemDelete
import dk.bjarkebjarke.tally.domain.list.ItemDenial
import dk.bjarkebjarke.tally.domain.list.ItemFilter
import dk.bjarkebjarke.tally.domain.list.ItemOrder
import dk.bjarkebjarke.tally.domain.list.ItemOrders
import dk.bjarkebjarke.tally.domain.list.ItemSorter
import dk.bjarkebjarke.tally.domain.list.ItemStep
import dk.bjarkebjarke.tally.domain.list.ItemUndo
import dk.bjarkebjarke.tally.domain.list.Items
import dk.bjarkebjarke.tally.domain.list.LastOpenedStore
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListRows
import dk.bjarkebjarke.tally.domain.list.LostAfterRestart
import dk.bjarkebjarke.tally.domain.list.OpenList
import dk.bjarkebjarke.tally.domain.list.OpenOrder
import dk.bjarkebjarke.tally.domain.list.OrderChoice
import dk.bjarkebjarke.tally.domain.list.OrderMove
import dk.bjarkebjarke.tally.domain.list.PinnedLists
import dk.bjarkebjarke.tally.domain.list.Pinning
import dk.bjarkebjarke.tally.domain.list.Progress
import dk.bjarkebjarke.tally.domain.list.RefusedStep
import dk.bjarkebjarke.tally.domain.list.Sharing
import dk.bjarkebjarke.tally.domain.list.StepsOffered
import dk.bjarkebjarke.tally.domain.list.fields
import dk.bjarkebjarke.tally.domain.list.filterItems
import dk.bjarkebjarke.tally.domain.list.progress
import dk.bjarkebjarke.tally.domain.start.UpdateRechecks
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/** What the open list shows (ITEM-04, ITEM-05; wireframes 05, 13, 22). */
sealed interface OpenListUiState {
    /** Nothing read yet, or no list chosen. */
    data object Loading : OpenListUiState

    /** A read answered that this phone does not hold the list: it needs the server (M2-116). */
    data object NotOnPhone : OpenListUiState

    /** The list is gone or no longer readable (SYNC-02): the screen leaves it. */
    data object Gone : OpenListUiState

    /** The list was just archived from its menu: the screen goes to the Lists screen (LIST-06.1). */
    data object Archived : OpenListUiState

    /**
     * [rows] are in the ITEM-05 order, only those [filter] lets through; [progress] counts all items.
     * [items]: all of them, in listener order, for the add and edit sheets' duplicate hint (M2-32).
     * [empty]: the list has no items at all (the filter hiding every item is not empty).
     */
    data class Loaded(
        val name: String,
        val kind: ListKind,
        val progress: Progress,
        val sharing: Sharing,
        val rows: List<ListItem>,
        val filter: ItemFilter,
        val empty: Boolean,
        val items: List<ListItem> = rows,
        /** The signed-in user created the list: only they may stop sharing it (OQ-2). */
        val mine: Boolean = false,
        /** The user's household name; null while in none (OQ-20), blank until it is read. */
        val household: String? = null,
        /** The list has a newer schemaVersion than this app knows: no edit control, an update prompt (M2-80.3). */
        val readOnly: Boolean = false,
        /** The user pinned the list: the menu offers Unpin (LIST-05.2). */
        val pinned: Boolean = false,
        /** The user archived the list: the menu offers Bring back and no Pin (LIST-06.3, LIST-06.4). */
        val archived: Boolean = false,
        /** Whether Undo and Redo have a step to take (ITEM-06.4, ITEM-07.4). */
        val steps: StepsOffered = StepsOffered(),
        /** The order the list is in (ITEM-08), also while its My order is not on this phone. */
        val sort: ItemOrder = ItemOrder.KIND,
        /** What moves are worked out from: in My order, read and not read-only (ITEM-08.5); else null, no handles. */
        val hand: HandRows? = null,
    ) : OpenListUiState
}

/**
 * A message over the open list (M2-33): a remove's Undo, a SYNC-02 message, or what came of Pin, Archive or a tap on
 * Undo or Redo (M3-05).
 */
sealed interface OpenListNotice {
    /** [item] was removed from this phone: shown with Undo. */
    data class Removed(
        val item: ListItem,
    ) : OpenListNotice

    /** Another member removed the item an edit, tick, delete or drag of this phone was for (SYNC-02.3). */
    data object ItemRemoved : OpenListNotice

    /** Said on the open list only, never on the home. */
    sealed interface Here : OpenListNotice

    /** What came of the list menu's Pin, Archive or Sort order, said over the list: each replaces the one before. */
    sealed interface OfMyRecord : Here

    /** What came of a pin or an unpin (LIST-05). */
    sealed interface OfPin : OfMyRecord

    /** What came of an archive that stays on the list, or of a bring back (LIST-06). */
    sealed interface OfArchive : OfMyRecord

    /** What a tap on Undo or Redo came to (M3-05): [n] tells two alike apart. */
    data class Stepped(
        val step: ItemStep,
        val redo: Boolean,
        val n: Int,
    ) : Here

    /** The list shown was pinned (LIST-05.1). */
    data object Pinned : OfPin

    /** The list shown was unpinned (LIST-05.2). */
    data object Unpinned : OfPin

    /** No more lists can be pinned (LIST-05.7). */
    data object PinsFull : OfPin

    /** The list shown is on the Lists screen again (LIST-06.4). */
    data object BroughtBack : OfArchive

    /** No more lists can be archived (LIST-06.6). */
    data object ArchiveFull : OfArchive

    /** What came of a choice of the list's order (ITEM-08). */
    sealed interface OfOrder : OfMyRecord

    /** My order was chosen on a shared list: who it applies to (ITEM-08.2). */
    data object MyOrderForAll : OfOrder

    /** The first choice of My order needs the whole list, which this phone does not hold (ITEM-08.8). */
    data object OrderNeedsConnection : OfOrder

    /** An add or Undo found the list full (L8). */
    data object ListFull : OpenListNotice

    /** A message without names for [count] losses of a kind: it grows while it shows. */
    sealed interface Counted : OpenListNotice {
        val count: Int
    }

    /** The server refused [count] items of mine as the list is full (SYNC-02.9). */
    data class ItemsNotAdded(
        override val count: Int,
    ) : Counted

    /** On the home only but for [NotStepped], with the names of what it is about but for the last two. */
    sealed interface Named : OpenListNotice

    /** [list] was archived in its menu: says where it is (LIST-06.1). */
    data class ListArchived(
        val listId: String,
        val list: String,
    ) : Named

    /** [ItemRemoved] on the home, where it says which [item] of which [list] (M2-266). */
    data class ItemRemovedFrom(
        val item: String,
        val list: String,
    ) : Named

    /** [count] more items removed from [list] than those the home names one by one (M2-370). */
    data class MoreItemsRemoved(
        val count: Int,
        val list: String,
    ) : Named

    /** [ListFull] on the home, where it says which [list] (M2-266). */
    data class NamedListFull(
        val list: String,
    ) : Named

    /** [ItemsNotAdded] on the home, where it says which [list]. */
    data class ItemsNotAddedTo(
        val count: Int,
        val list: String,
    ) : Named

    /** The server refused my Undo or Redo [step], as someone else changed the item it would delete (M3-26). */
    data class NotStepped(
        val step: RefusedStep,
    ) : Named

    /** A shared list left while its delete was sent is still there (LIST-04.3): the text has no name. */
    data object NeedsConnection : Named

    /** Share or Stop sharing failed after its list was left (M2-335.1.1): the text has no name. */
    data object SharingFailed : Named

    /** A message of changes that were not saved, in words with no name or count. */
    sealed interface Unsaved : OpenListNotice

    /** Changes not answered when the app last ended were refused since (SYNC-02.7): one message, whatever they were. */
    data object ChangesLost : Unsaved

    /** The list was deleted, unshared or is no longer readable: the screen leaves it (SYNC-02.4, SYNC-02.5). */
    data object ListGone : OpenListNotice

    /** A change the phone had no room for (SYNC-01.6): one message, however many came while it showed. */
    data object OutOfStorage : Unsaved

    /**
     * Changes of this phone the server's rules rejected again after their resend were dropped (M2-79, V4): [count] of
     * them while the message showed, one message for all.
     */
    data class ChangesDropped(
        override val count: Int,
    ) : Counted
}

/**
 * What the open list asks besides its list: the update gate's [rechecks], my [pins] and [archive], and what a restart
 * [lost].
 */
class OpenListAsks
    @Inject
    constructor(
        val rechecks: UpdateRechecks,
        val pins: PinnedLists,
        val archive: ArchivedLists,
        val lost: LostAfterRestart,
        val orders: ItemOrders,
    )

/**
 * What the open list's state asks of others: [rechecks] of the update gate, [background] to run its work on, my
 * [pins] and [archive], what a restart [lost], and [orders], My order of the list shown.
 */
class OpenListWork(
    val rechecks: UpdateRechecks = UpdateRechecks(),
    val background: CoroutineContext = EmptyCoroutineContext,
    val pins: PinnedLists = NoPins,
    val lost: RestartLoss = RestartLoss(),
    val archive: ArchivedLists = NoArchive,
    val orders: ItemOrders = NoOrders,
) {
    /** One sorter for each open; the tests put a counting one here. */
    internal var sorter: () -> ItemSorter = { ItemSorter() }

    /** [listId]'s order, read in the background; not read at first, as nothing comes while the copy has no list. */
    fun order(listId: String) = orders.open(listId).flowOn(background).onStart { emit(OpenOrder.Loading) }
}

/** [found] has a value when changes were lost over a restart ([LostAfterRestart.found]); [told] once shown. */
class RestartLoss(
    val found: Flow<Unit> = emptyFlow(),
    val told: () -> Unit = {},
)

/** For the tests of what pins nothing; the app's model always gets the real ones. */
private object NoPins : PinnedLists {
    override fun pinned() = flowOf(emptySet<String>())

    override suspend fun pin(listId: String) = Pinning.Failed

    override suspend fun unpin(listId: String) = Pinning.Failed
}

/** For the tests of lists in today's order; the app's model always gets the real ones. */
private object NoOrders : ItemOrders {
    override fun open(listId: String) = flowOf(OpenOrder.Today)

    override suspend fun choose(
        listId: String,
        order: ItemOrder,
    ) = OrderChoice.Failed

    override suspend fun move(
        listId: String,
        move: HandMove,
    ) = OrderMove.Failed
}

/** For the tests of what archives nothing; the app's model always gets the real ones. */
private object NoArchive : ArchivedLists {
    override fun archived() = flowOf(emptySet<String>())

    override suspend fun archive(listId: String) = Archiving.Failed

    override suspend fun unarchive(listId: String) = Archiving.Failed
}

/**
 * The open list's state (M2-31): the list and its items in order (ITEM-05), the "Missing" and "Have" filters (OQ-8,
 * stored per list on this phone) and the tick (ITEM-04). The list's last-opened time is stored once per open, at its
 * first reading (M2-26, L18): a list that is gone is not stamped. The items are read and sorted on [work]'s
 * background, not on the thread that draws (M2-129). Hilt builds it with the phone's clock and the default dispatcher;
 * tests pass their own, or none to stay on the caller's thread.
 */
@HiltViewModel
class OpenListViewModel(
    private val items: Items,
    internal val lastOpened: LastOpenedStore,
    private val me: CurrentMembership,
    private val details: HouseholdDetails,
    private val work: OpenListWork = OpenListWork(),
    private val now: () -> Long,
) : ViewModel() {
    @Inject
    constructor(
        items: Items,
        lastOpened: LastOpenedStore,
        me: CurrentMembership,
        details: HouseholdDetails,
        asks: OpenListAsks,
        dispatchers: AppDispatchers,
    ) : this(
        items,
        lastOpened,
        me,
        details,
        OpenListWork(
            asks.rechecks,
            dispatchers.default,
            asks.pins,
            RestartLoss(asks.lost.found, asks.lost::told),
            asks.archive,
            asks.orders,
        ),
        System::currentTimeMillis,
    )

    private val request = MutableStateFlow<Request?>(null)

    internal val orders: ItemOrders get() = work.orders

    /** A new number for each [open], null while no list is: what was asked in one opening is not told in another. */
    internal val opening: Int? get() = request.value?.n

    /** The last move of the list shown, for the screen to say and keep in view. */
    internal val moved = MutableStateFlow<Moved?>(null)
    internal var moveCount = 0 // never back to 0: the screen tells one move from the next by it

    /** The row under a finger, or just dropped; the screen shows its list instead of [uiState]. */
    internal val dragging = MutableStateFlow<Dragging?>(null)
    private var requests = 0

    /** A new one for each [open] and [close], so a list opened anew waits again (M2-384.1). */
    internal var fetchingWait by mutableStateOf(FetchingWait())
        private set

    /** The filter chosen since the last [open]; null while the stored one still holds. */
    internal val chosen = MutableStateFlow<ItemFilter?>(null)

    private val staying = StayingRows(viewModelScope)

    /** The choice of each list's order that may still wait to be written: a newer one cancels it. */
    private val choosing = mutableMapOf<String, Job>()

    /** The open whose list has been shown: reading it again starts from that list, not from Loading. */
    private var loaded: Request? = null

    @OptIn(ExperimentalCoroutinesApi::class)
    val uiState: StateFlow<OpenListUiState> =
        request
            .flatMapLatest { request ->
                // Loading first, so the list that was shown before is not drawn again for this one.
                if (request ==
                    null
                ) {
                    flowOf(OpenListUiState.Loading)
                } else {
                    shown(request.id)
                        .combine(items.steps.offered(request.id)) { state, offered ->
                            if (state is OpenListUiState.Loaded) state.copy(steps = offered) else state
                        }.combine(leaving) { state, left ->
                            if (left?.n == request.n) left.to else state
                        }.onStart { emit(OpenListUiState.Loading) }
                        // Back after 5 s in the background: what was last shown stays, with its scroll position, until
                        // the list is read again (M2-116), and while its My order is read (M2-270.8.1)
                        .filter {
                            loaded != request || it is OpenListUiState.Loaded || it is OpenListUiState.Gone ||
                                it is OpenListUiState.Archived
                        }.onEach {
                            if (it is OpenListUiState.Loaded) loaded = request
                            endDragIfGone(it) { forHome.sayUnkept(info, OpenListNotice.ItemRemoved) }
                        }
                }
            }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), OpenListUiState.Loading)

    // A SYNC-02 message is shown over a pending Undo and the Undo comes back after it (OQ-39, R1-02).
    private val undoable = MutableStateFlow<ListItem?>(null)
    private val info = MutableStateFlow<OpenListNotice?>(null)

    /** The open that the screen is to leave: its list is lost, or was archived from its menu. */
    private val leaving = MutableStateFlow<Leaving?>(null)
    private val seenNames = SeenNames()
    private var taps = 0
    private val forHome = ForHome()

    internal val elsewhere = LostElsewhere(seenNames)

    /** What a restart lost, while a list is open: a start that Android restores is back on it, not on the home. */
    private val overRestart: StateFlow<HomeNotice?> =
        combine(request, elsewhere.overRestart) { open, lost -> lost.takeIf { open != null } }
            .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** The message to show, null for none (M2-33). */
    val notice: StateFlow<OpenListNotice?> =
        combine(info, overRestart, undoable) { message, lost, removed ->
            message ?: lost?.notice ?: removed?.let { OpenListNotice.Removed(it) }
        }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** What the home says: that a list is gone or archived, and the changes lost on lists not open (#964). */
    val homeNotice: StateFlow<HomeNotice?> = elsewhere.first.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    init {
        viewModelScope.launch { elsewhere.clearAtSignOut(me) }
        viewModelScope.launch { work.lost.found.collect { elsewhere.lostAfterRestart(work.lost.told) } }
        viewModelScope.launch {
            items.denials.collect { denial ->
                // V4 (M2-79): a change the live rules rejected may mean the app is too old: the update gate reads again
                // but not one this phone had no room to send, or to send again: the read writes too (M2-372)
                if (denial.kind == DeniedWrite.Rejected && !denial.noRoom) work.rechecks.ask()
                if (denial.listId != request.value?.id || elsewhere.isDeletedHere(denial.listId)) {
                    return@collect elsewhere.denied(denial)
                }
                when (denial.kind) {
                    DeniedWrite.ItemRemoved -> {
                        forHome.say(info, OpenListNotice.ItemRemoved, seenNames.notice(denial), denial)
                    }

                    DeniedWrite.ListFull -> {
                        val count = forHome.notAdded(denial)
                        val here = OpenListNotice.ItemsNotAdded(count)
                        forHome.say(info, here, seenNames.notice(denial), denial)
                    }

                    DeniedWrite.AccessLost -> {
                        // The shown list can no longer be read: leave it and say so (SYNC-02.4, SYNC-02.5)
                        leaving.value = request.value?.let { Leaving(it.n, OpenListUiState.Gone) }
                        info.value = OpenListNotice.ListGone
                        elsewhere.lost(denial.listId, denial.onShown)
                    }

                    DeniedWrite.Rejected -> {
                        // Dropped after its resend (SYNC-02.6): one message, counting those that come while it shows;
                        // a pending ListGone stays, the list is already left (SYNC-02.4, SYNC-02.5)
                        if (info.value == OpenListNotice.ListGone) {
                            return@collect elsewhere.lost(denial.listId, denial.onShown)
                        }
                        val shown = (info.value as? OpenListNotice.ChangesDropped)?.count ?: 0
                        val one = denial.droppedNotice() // the home counts the dropped changes again
                        val here = if (denial.noRoom) one else OpenListNotice.ChangesDropped(shown + 1)
                        forHome.say(info, here, one, denial)
                    }

                    DeniedWrite.Stale -> {
                        val refused = OpenListNotice.NotStepped(denial.step ?: return@collect)
                        forHome.say(info, refused, refused, denial)
                    }

                    else -> {
                        return@collect // benign and the rest show nothing (SYNC-02)
                    }
                }
            }
        }
    }

    /** Removes [itemId] at once, no confirmation (ITEM-03.1, OQ-10): the notice then offers [undo] until it is left. */
    fun remove(itemId: String) {
        val id = request.value?.id ?: return
        viewModelScope.launch {
            val deleted = items.delete(id, itemId)
            if (deleted is ItemDelete.Deleted && request.value?.id == id) {
                // the snackbar of this removal is not to wait under the message of an earlier step
                info.update { if (it is OpenListNotice.Stepped) null else it }
                undoable.value = deleted.item
            }
        }
    }

    /**
     * Takes back ([redo]: puts on again) my newest change of the list shown (ITEM-06, ITEM-07). The tap replaces the
     * message of an earlier tap or pin at once. The snackbar of a removal stays, unless the step puts that item back
     * (flow.md 5.1). A message of something lost is not replaced (SYNC-02), so the step is then not said.
     */
    fun step(redo: Boolean) {
        val asked = request.value ?: return
        info.update { it.takeIf { shown -> shown !is OpenListNotice.Here } }
        viewModelScope.launch {
            val step = if (redo) items.steps.redo(asked.id) else items.steps.undo(asked.id)
            if (request.value != asked) return@launch
            if (undoable.value?.let(step::putsBack) == true) undoable.value = null
            // overRestart: a message of something lost that is not in info (SYNC-02.7)
            if (step.said && overRestart.value == null) {
                val message = OpenListNotice.Stepped(step, redo, ++taps)
                info.update { if (it == null || it is OpenListNotice.Here) message else it }
            }
        }
    }

    /** Puts the removed item back as it was (ITEM-03.1) and clears the notice. */
    fun undo() {
        val id = request.value?.id ?: return
        val removed = undoable.value ?: return
        undoable.value = null
        viewModelScope.launch {
            // ListFull and Failed: the list tells of a full list itself, through the denials or not at all (L8)
            if (items.undo(id, removed) == ItemUndo.ListFull) {
                val full = ItemDenial(id, removed.id, DeniedWrite.ListFull)
                forHome.say(info, OpenListNotice.ListFull, seenNames.listFull(id), full)
            }
        }
    }

    /**
     * Clears [over], the message that was shown, and no newer one: a message over an Undo brings the Undo back. The
     * phone's record then forgets the lost changes it told of (M2-213.4).
     */
    fun dismissNotice(over: OpenListNotice? = notice.value) {
        when (over) {
            OpenListNotice.ChangesLost -> overRestart.value?.onOver?.invoke()
            is OpenListNotice.Removed -> undoable.compareAndSet(over.item, null)
            else -> if (info.compareAndSet(over, null)) forHome.over(over, info)
        }
    }

    /** Shows [id]'s list with the filter it was left with; every call reads it afresh, also after it ended as Gone. */
    fun open(id: String) {
        chosen.value = null
        staying.end()
        undoable.value = null
        info.value = null
        moved.value = null
        dragging.value = null
        elsewhere.opened(id)
        forHome.opened()
        request.value = Request(id, ++requests)
        fetchingWait = FetchingWait()
    }

    /** The screen has left the list: nothing is shown until the next [open]. */
    fun close() {
        val left = request.value?.id
        request.value = null
        fetchingWait = FetchingWait()
        staying.end()
        left?.let(items.steps::close) // its steps are for as long as it is on the screen (M3-04.3)
        // The Undo goes with the list; a message that was not over goes on to the home, as that of a list that is gone
        // does (SYNC-02.4)
        undoable.value = null
        moved.value = null
        dragging.value = null
        info.value?.takeIf { it != OpenListNotice.ListGone }?.let {
            info.value = null
            forHome.of(it).forEach { told -> elsewhere.tell(told.notice, told.denial, told.onOver) }
        }
    }

    /** Whether [id] is the list being shown: a recreated screen keeps it instead of opening it again. */
    fun shows(id: String): Boolean = request.value?.id == id

    /** Shows what [filter] lets through, and remembers it for this list (M2-170). */
    fun setFilter(filter: ItemFilter) {
        val id = request.value?.id ?: return
        chosen.value = filter
        staying.end()
        viewModelScope.launch { lastOpened.saveFilter(id, filter) }
    }

    /** Makes [change] to the list shown and says what came of it; an archived list is left (LIST-06.1). */
    fun mark(change: ListMark) {
        val asked = request.value ?: return
        val name = (uiState.value as? OpenListUiState.Loaded)?.name.orEmpty()
        if (change is ListMark.Order) {
            choosing.remove(asked.id)?.cancel()
            info.update { it.takeIf { said -> said !is OpenListNotice.OfOrder } }
        }
        val made =
            viewModelScope.launch {
                val said = work.make(change, asked.id, name)
                if (said == OpenListNotice.BroughtBack) elsewhere.broughtBack(asked.id)
                // The home says where an archived list is, also when it was left before the answer came
                if (said is OpenListNotice.ListArchived) {
                    elsewhere.tell(said) {}
                    if (request.value == asked) leaving.value = Leaving(asked.n, OpenListUiState.Archived)
                } else if (said is OpenListNotice.OfMyRecord && request.value == asked) {
                    // A message of something lost is not replaced by it (SYNC-02), so this one is then not said.
                    info.update { if (it == null || it is OpenListNotice.Here) said else it }
                }
            }
        if (change is ListMark.Order) choosing[asked.id] = made
    }

    /**
     * Ticks or unticks [itemId] (ITEM-04): queued at once, also offline; the item keeps its place, also for a while
     * under a filter that would hide it (ITEM-05.8).
     */
    fun setHave(
        itemId: String,
        have: Boolean,
    ) {
        val id = request.value?.id ?: return
        staying.tap(itemId) // before the write, so the list with the new tick already keeps the row
        // Removed (a delete elsewhere) and Failed (signed out, or a full phone) change nothing on screen: the open
        // list's own listener shows the item gone, the start gates leave a signed-out screen, denials tell of no room.
        viewModelScope.launch { items.setHave(id, itemId, have) }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun shown(id: String): Flow<OpenListUiState> {
        var stamped = false
        val sorter = work.sorter() // of this open: it keeps the name keys and the last order
        val open =
            // flowOn moves what is above it: the snapshots become items off the main thread, the rest stays on it.
            // No queue: a snapshot waits for the one before it to be taken, so the data layer can drop stale ones
            items.open(id).onEach(seenNames::see).flowOn(work.background).buffer(Channel.RENDEZVOUS).onEach {
                if (it == OpenList.AccessLost) { // not NeverSaved: its denials tell of it (SYNC-02.6)
                    info.value = OpenListNotice.ListGone
                    elsewhere.lost(id)
                }
                if (it is OpenList.Open && !stamped) {
                    stamped = true
                    viewModelScope.launch { lastOpened.save(id, now()) }
                }
            }
        return me.current().flatMapLatest { user ->
            if (user == null) {
                loaded = null // signed out, or the membership listener failed: no rows are kept for nobody
                flowOf(OpenListUiState.Loading)
            } else {
                val hid = user.householdId
                val householdName =
                    hid?.let {
                        details
                            .household(it)
                            .map { h -> (h as? HouseholdState.Live)?.name.orEmpty() }
                            .onStart { emit("") } // rows at once (offline, no cached household doc); the name fills in
                    } ?: flowOf(null)
                val names =
                    user.householdId?.let { hid ->
                        details
                            .members(hid)
                            .map { members -> members.orEmpty().associate { it.uid to it.displayName } }
                            .onStart { emit(emptyMap()) } // rows at once (offline, no cached members); names fill in
                    } ?: flowOf(emptyMap())
                // Rows at once: the marks only pick the menu's entries
                val marks = work.marks(id)
                // Waits for the stored filter, so the whole list is not drawn before it is read
                val filter =
                    flow { emit(lastOpened.filter(id)) }
                        .combine(chosen) { stored, now -> now ?: stored }
                        .combine(staying.ids) { shown, _ -> shown } // again when rows stop staying
                combine(
                    open.combine(work.order(id), ::Pair),
                    names,
                    filter,
                    householdName,
                    marks,
                ) { (read, hand), named, kept, household, own -> Inputs(read, hand, named, kept, household, own) }
                    .conflate() // while a sort runs, only the newest of what arrives is sorted next
                    .map {
                        withContext(work.background) {
                            // the newest ids, not those of when the inputs were combined
                            sorter
                                .state(it, user.uid, staying.ids.value)
                                .withOwn(it, user.uid)
                        }
                    }
            }
        }
    }
}

/** A change from the list's menu: of my own record, or of the list's order. */
sealed interface ListMark {
    /** Pin, or Unpin (LIST-05). */
    data class Pin(
        val on: Boolean,
    ) : ListMark

    /** Archive, or Bring back (LIST-06). */
    data class Archive(
        val on: Boolean,
    ) : ListMark

    /** By name or release year, or My order (ITEM-08), for everyone; [news] says so of a shared list's My order. */
    data class Order(
        val order: ItemOrder,
        val news: Boolean,
    ) : ListMark
}

/** Whether the list shown is shared, or not known to be private: its delete then needs a connection (LIST-04.3). */
fun OpenListViewModel.showsShared(): Boolean = (uiState.value as? OpenListUiState.Loaded)?.sharing != Sharing.Private

/** Pins or unpins the list shown (LIST-05), also a read-only one. */
fun OpenListViewModel.setPinned(pinned: Boolean) = mark(ListMark.Pin(pinned))

/** Archives the list shown, which is then left, or brings it back (LIST-06), also a read-only one. */
fun OpenListViewModel.setArchived(archived: Boolean) = mark(ListMark.Archive(archived))

/** Makes [change] to the list [listId], named [name]: what to say of it, null for nothing. */
private suspend fun OpenListWork.make(
    change: ListMark,
    listId: String,
    name: String,
): OpenListNotice? =
    when (change) {
        is ListMark.Pin -> {
            (if (change.on) pins.pin(listId) else pins.unpin(listId)).notice(change.on)
        }

        is ListMark.Archive -> {
            if (change.on) {
                when (archive.archive(listId)) {
                    Archiving.Sent -> OpenListNotice.ListArchived(listId, name)
                    Archiving.Full -> OpenListNotice.ArchiveFull
                    Archiving.Failed -> null
                }
            } else {
                OpenListNotice.BroughtBack.takeIf { archive.unarchive(listId) == Archiving.Sent }
            }
        }

        is ListMark.Order -> {
            when (orders.choose(listId, change.order)) {
                OrderChoice.Queued -> OpenListNotice.MyOrderForAll.takeIf { change.news }
                OrderChoice.NeedsConnection -> OpenListNotice.OrderNeedsConnection
                OrderChoice.ReadOnly, OrderChoice.Failed -> null
            }
        }
    }

/** Whether I pinned and whether I archived the list [id], false until read. */
private fun OpenListWork.marks(id: String): Flow<Marks> =
    combine(
        pins.pinned().map { id in it }.onStart { emit(false) },
        archive.archived().map { id in it }.onStart { emit(false) },
        ::Marks,
    ).distinctUntilChanged()

private fun ItemSorter.state(
    inputs: Inputs,
    myUid: String,
    staying: Set<String>,
): OpenListUiState =
    when (val read = inputs.read) {
        OpenList.Loading -> {
            OpenListUiState.NotOnPhone
        }

        OpenList.AccessLost, OpenList.NeverSaved -> {
            OpenListUiState.Gone
        }

        is OpenList.Open -> {
            shown(read, inputs, myUid, staying) ?: OpenListUiState.Loading
        }
    }

/** The list as the screen shows it; null while it is in My order and that is not read yet (M2.md K13). */
private fun ItemSorter.shown(
    read: OpenList.Open,
    inputs: Inputs,
    myUid: String,
    staying: Set<String>,
): OpenListUiState.Loaded? {
    val sorted = inOrder(read, inputs.order) ?: return null
    val list = read.list
    val items = read.items
    return OpenListUiState.Loaded(
        name = list.name,
        kind = list.kind,
        progress = progress(items),
        sharing = ListRows.sharingOf(list, myUid, inputs.names),
        rows = sorted.filter { it.id in staying || filterItems(listOf(it), inputs.filter).isNotEmpty() },
        filter = inputs.filter,
        empty = items.isEmpty(),
        items = items,
        readOnly = !list.editable,
        sort = list.sort,
        hand =
            (inputs.order as? OpenOrder.ByHand)
                ?.takeIf { list.sort == ItemOrder.HAND && list.editable }
                ?.let { HandRows(it.order, read) },
    )
}

/** The items in the list's order; null while My order is not read ([OpenOrder.Today] beside it means that too). */
private fun ItemSorter.inOrder(
    read: OpenList.Open,
    hand: OpenOrder,
): List<ListItem>? {
    val list = read.list
    val items = read.items
    if (list.sort != ItemOrder.HAND) return sort(list.kind, items)
    return when (hand) {
        is OpenOrder.ByHand -> hand.order.sort(items, read.unconfirmed)
        OpenOrder.NoDocument -> sort(list.kind, items)
        OpenOrder.Loading, OpenOrder.Today -> null
    }
}

/** What is the user's own about the list: that they made it, their household, their pin and archive mark. */
private fun OpenListUiState.withOwn(
    inputs: Inputs,
    myUid: String,
): OpenListUiState =
    if (this is OpenListUiState.Loaded && inputs.read is OpenList.Open) {
        copy(
            mine = inputs.read.list.createdBy == myUid,
            household = inputs.household,
            pinned = inputs.marks.pinned,
            archived = inputs.marks.archived,
        )
    } else {
        this
    }

private fun Pinning.notice(pinned: Boolean): OpenListNotice.OfPin? =
    when (this) {
        Pinning.Sent -> if (pinned) OpenListNotice.Pinned else OpenListNotice.Unpinned
        Pinning.Full -> OpenListNotice.PinsFull
        Pinning.Failed -> null
    }

/** Whether a message says what came of the tap: the rest leave nothing to say. */
private val ItemStep.said: Boolean
    get() =
        when (this) {
            is ItemStep.Done, is ItemStep.ChangedSince, is ItemStep.MovedSince, is ItemStep.Skipped,
            ItemStep.ListFull,
            -> true

            ItemStep.ReadOnly, ItemStep.Nothing, ItemStep.Failed -> false
        }

/** Whether this step put [removed] back, so the snackbar of its removal has nothing left to undo. */
private fun ItemStep.putsBack(removed: ListItem): Boolean {
    val end = (this as? ItemStep.Skipped)?.end ?: this
    val added = (end as? ItemStep.Done)?.change as? HistoryChange.Add ?: return false
    return added.item.fields == removed.fields && added.item.have == removed.have
}

private const val STOP_TIMEOUT_MS = 5_000L

/** What one state of the open list is made of. */
private data class Inputs(
    val read: OpenList,
    val order: OpenOrder,
    val names: Map<String, String>,
    val filter: ItemFilter,
    val household: String?,
    val marks: Marks,
)

/** My marks of one list. */
private data class Marks(
    val pinned: Boolean,
    val archived: Boolean,
)

/** The open [n] is to be left, showing [to]: its list is gone, or was archived. */
private data class Leaving(
    val n: Int,
    val to: OpenListUiState,
)

/** One [OpenListViewModel.open]: [n] tells two opens of the same list apart. */
private data class Request(
    val id: String,
    val n: Int,
)
