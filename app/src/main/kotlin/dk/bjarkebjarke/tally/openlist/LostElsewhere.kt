package dk.bjarkebjarke.tally.openlist

import dk.bjarkebjarke.tally.domain.household.CurrentMembership
import dk.bjarkebjarke.tally.domain.list.DeniedWrite
import dk.bjarkebjarke.tally.domain.list.ItemDenial
import dk.bjarkebjarke.tally.domain.list.OpenList
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import java.util.concurrent.ConcurrentHashMap

/**
 * A message the home or the Archived screen shows ([OpenListViewModel.homeNotice]); [onOver] once it was shown to its
 * end: one cut off by leaving the screen is shown again. Two are equal only when they are the same one, so an equal
 * text is shown again.
 */
class HomeNotice(
    val notice: OpenListNotice,
    internal val denial: ItemDenial? = null,
    over: () -> Unit,
) {
    private val overs = mutableListOf(over)

    val onOver: () -> Unit = { overs.forEach { it() } }

    /** Another loss is told of by this message: [over] runs with its own. */
    internal fun join(over: () -> Unit) = overs.plusAssign(over)
}

/**
 * The messages that wait for the home: the SYNC-02 ones (#964, M2-128), that the open list is gone or a change was lost
 * on a list that is not open, and where an archived list is (LIST-06.1). In the order they came: one per kind however
 * many changes were lost, with the dropped changes counted (SYNC-02.6) and the items not added to a full list, each
 * once (SYNC-02.9), and one per name where [names] has it (M2-266), but of a list's removed items only the first [NAMED]
 * messages name them and one counts the rest (M2-370). A lost list, dropped changes and a full phone (one message,
 * M2-375) do not wait behind these. What the record on the phone keeps of a loss goes with its message
 * ([ItemDenial.onShown]): forgotten once that was shown to its end, and not when a sign-out cuts it off (M2-213.4). On
 * the main thread only.
 */
internal class LostElsewhere(
    private val names: SeenNames,
) {
    private val waiting = MutableStateFlow<List<HomeNotice>>(emptyList())

    /** The message to show now; null for none. */
    val first: Flow<HomeNotice?> = waiting.map { it.firstOrNull() }

    /**
     * The lists whose loss needs no message (any more): true while it waits and may be cut off. A change needs the list
     * open, so a loss after the next [opened] is a new one, also for the next user.
     */
    private val known = mutableMapOf<String, Boolean>()

    /** The lists that were lost, or deleted here, and are not [opened] since. */
    val gone: Set<String> get() = known.keys

    /** By list id, the removed items its latest messages tell of, while they wait ([Removals.waits], M2-370). */
    private val removals = mutableMapOf<String, Removals>()

    private val notAdded = NotAddedCounts()

    /** The lists the user deleted here and has not opened since. */
    private val deletedHere = mutableSetOf<String>()

    /** The messages that still wait and are [untrue] by now go. */
    fun drop(untrue: (OpenListNotice) -> Boolean) = waiting.update { now -> now.filterNot { untrue(it.notice) } }

    fun opened(listId: String) {
        known -= listId
        deletedHere -= listId
    }

    /** The list [listId] is lost: said once. [onShown] goes with that message, or runs now if it was said already. */
    fun lost(
        listId: String,
        onShown: () -> Unit = {},
    ) {
        val gone = waiting.value.firstOrNull { it.notice == OpenListNotice.ListGone }
        if (listId in known) return if (gone == null) onShown() else gone.join(onShown)
        known[listId] = true
        tell(OpenListNotice.ListGone) {
            known.replaceAll { _, _ -> false } // one message for all the lists lost
            onShown()
        }
    }

    /**
     * The user deletes the list [listId] here: its loss is not told of, but other late denials are (#920). [open]: a
     * shared one, still open while its delete is sent (LIST-04.3); it is [opened] again if it is kept.
     */
    fun deletedHere(
        listId: String,
        open: Boolean = false,
    ) {
        known[listId] = false
        if (!open) deletedHere += listId
    }

    /** The user deleted the list [listId] here: what is denied of it is the home's, also while it is still leaving. */
    fun isDeletedHere(listId: String): Boolean = listId in deletedHere

    fun denied(denial: ItemDenial) {
        when (denial.kind) {
            DeniedWrite.ItemRemoved, DeniedWrite.ListFull -> tell(names.notice(denial), denial, denial.onShown)
            DeniedWrite.AccessLost -> lost(denial.listId, denial.onShown)
            DeniedWrite.Rejected -> tell(denial.droppedNotice(), onShown = denial.onShown)
            DeniedWrite.Stale -> denial.step?.let { tell(OpenListNotice.NotStepped(it), onShown = denial.onShown) }
            else -> Unit // benign and the rest show nothing (SYNC-02)
        }
    }

    /**
     * [notice] waits its turn, or joins the one that says it already; [onShown] once that was shown to its end.
     * [denial] is what it is said for, where that names the item.
     */
    fun tell(
        notice: OpenListNotice,
        denial: ItemDenial? = null,
        onShown: () -> Unit,
    ) {
        val itemId = denial?.itemId
        if (denial != null && (notice is OpenListNotice.ItemsNotAdded || notice is OpenListNotice.ItemsNotAddedTo)) {
            val message = notAdded.count(denial, notice, waiting.value) { counted, old -> add(counted, {}, old) }
            return message.join(onShown)
        }
        if (notice is OpenListNotice.ItemRemovedFrom && itemId != null) {
            return removed(denial.listId, itemId, notice, onShown)
        }
        // Equal ones say the same, also two items of one name; the dropped changes are one, counted
        val same =
            waiting.value.firstOrNull {
                it.notice == notice ||
                    (notice is OpenListNotice.ChangesDropped && it.notice is OpenListNotice.ChangesDropped)
            }
        val before = same?.notice
        when {
            same == null -> add(notice, onShown)
            notice !is OpenListNotice.ChangesDropped || before !is OpenListNotice.ChangesDropped -> same.join(onShown)
            else -> add(notice.copy(count = before.count + notice.count), onShown, same)
        }
    }

    /** The item [itemId] of [listId] is told of by name, with [notice], or in the count of those after the named. */
    private fun removed(
        listId: String,
        itemId: String,
        notice: OpenListNotice.ItemRemovedFrom,
        onShown: () -> Unit,
    ) {
        val told =
            removals[listId]?.takeIf { it.waits(waiting.value) }
                ?: Removals().also { removals[listId] = it }
        val counted = itemId in told.counted
        // The message that tells of this item already, else one that says the same
        val message =
            if (counted) {
                told.rest
            } else {
                told.named[itemId]?.takeIf { it in waiting.value } ?: waiting.value.firstOrNull { it.notice == notice }
            }
        when {
            message != null -> {
                message.join(onShown)
                if (!counted) told.named[itemId] = message
            }

            itemId in told.named -> {
                onShown() // its message was shown
            }

            told.hasNameLeft() -> {
                told.named[itemId] = add(notice, onShown)
            }

            else -> {
                told.counted += itemId
                val more = OpenListNotice.MoreItemsRemoved(told.counted.size, notice.list)
                told.rest = add(more, onShown, told.rest)
            }
        }
    }

    /** The message of [lostAfterRestart] while it waits, whatever its turn: the open list shows it too. */
    val overRestart: Flow<HomeNotice?> = waiting.map { it.ofRestart() }

    /** SYNC-02.7: changes an earlier process left were refused; found again until told, but said once. [over]: told. */
    fun lostAfterRestart(over: () -> Unit) {
        if (waiting.value.ofRestart() == null) add(OpenListNotice.ChangesLost, over)
    }

    /**
     * [notice] as a new message of the queue, which it leaves once it is over; [over] runs then. In place of [old] it
     * takes that one's turn and tells of what [old] told of too.
     */
    private fun add(
        notice: OpenListNotice,
        over: () -> Unit,
        old: HomeNotice? = null,
    ): HomeNotice {
        lateinit var told: HomeNotice
        told =
            HomeNotice(notice) {
                waiting.update { it - told }
                (old?.onOver ?: over)()
            }
        if (old != null) told.join(over)
        waiting.update { now -> if (old == null) now.withNew(told) else now.map { if (it == old) told else it } }
        return told
    }

    /**
     * The next user is not told of this one's changes: signed out, none waits. [me] is read only while one does; it
     * gives null for a failed read too, and the messages then go as well.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    suspend fun clearAtSignOut(me: CurrentMembership) =
        waiting
            .map { it.isNotEmpty() }
            .distinctUntilChanged()
            .flatMapLatest { if (it) me.current() else emptyFlow() }
            .collect {
                if (it != null) return@collect
                waiting.value = emptyList()
                known.values.removeAll { waits -> waits }
            }
}

/**
 * The delete of a shared list [ended] after the user had left the list, which is still there: a loss of it is told of
 * again, and that the delete needs a connection (LIST-04.3). Its denial tells of a refused one.
 */
internal fun LostElsewhere.deleteEnded(ended: DeleteEnded) {
    opened(ended.listId)
    if (ended.end == DeleteEnd.NeedsConnection) tell(OpenListNotice.NeedsConnection) {}
}

/** What is said of one change that was rejected: that the phone had no room for it (M2-375), or that it was dropped. */
internal fun ItemDenial.droppedNotice(): OpenListNotice =
    if (noRoom) OpenListNotice.OutOfStorage else OpenListNotice.ChangesDropped(1)

/** Whether no later start tells of what this message tells of, so another one must not end it. */
private fun OpenListNotice.toldOnlyNow(): Boolean =
    this is OpenListNotice.NotStepped || this == OpenListNotice.OutOfStorage

/** The list [listId] is on the Lists screen again: a message that it was archived, still waiting, is not true. */
internal fun LostElsewhere.broughtBack(listId: String) = drop { (it as? OpenListNotice.ListArchived)?.listId == listId }

/**
 * Share or Stop sharing [failed] on lists that were left and is not [told] yet: said once for all, but not of a list
 * lost while open or deleted here. None left, as its list is open or was tried again: the message is over (M2-335.1.1).
 */
internal fun LostElsewhere.sharingFailed(
    failed: List<SharingFailed>,
    told: (SharingFailed) -> Unit,
) {
    val (over, kept) = failed.partition { it.listId in gone }
    over.forEach(told)
    if (kept.isEmpty()) {
        drop { it == OpenListNotice.SharingFailed }
    } else {
        tell(OpenListNotice.SharingFailed) { kept.forEach(told) }
    }
}

private fun List<HomeNotice>.ofRestart() = firstOrNull { it.notice == OpenListNotice.ChangesLost }

/** The items not added that a message counts, by list id, or null for the lists whose name is not known. */
private class NotAddedCounts {
    private class Told(
        val message: HomeNotice,
        val items: Set<Pair<String, String?>>,
    )

    private val byList = mutableMapOf<String?, Told>()

    /**
     * The message of [queue] that counts the item of [denial], each item once however often it is told: the one that
     * counts it already, else a new one that [add] puts in the place of the one before, if that still waits.
     */
    fun count(
        denial: ItemDenial,
        notice: OpenListNotice,
        queue: List<HomeNotice>,
        add: (OpenListNotice, HomeNotice?) -> HomeNotice,
    ): HomeNotice {
        val key = denial.listId.takeIf { notice is OpenListNotice.ItemsNotAddedTo }
        val told = byList[key]?.takeIf { it.message in queue }
        val item = denial.listId to denial.itemId
        if (told != null && item in told.items) return told.message
        val items = told?.items.orEmpty() + item
        val counted =
            when (notice) {
                is OpenListNotice.ItemsNotAddedTo -> notice.copy(count = items.size)
                else -> OpenListNotice.ItemsNotAdded(items.size)
            }
        return add(counted, told?.message).also { byList[key] = Told(it, items) }
    }
}

/** How many of a list's removed items are named one by one before the rest are counted (owner, 8087343121). */
private const val NAMED = 3

/** The removed items of one list that are told of together: by name, then in the count of the [rest] (M2-370). */
private class Removals {
    /** The message that names each item, by its id. */
    val named = mutableMapOf<String, HomeNotice>()
    val counted = mutableSetOf<String>()
    var rest: HomeNotice? = null

    /** Whether another message may name items: messages are counted, as items of one name share one. */
    fun hasNameLeft(): Boolean = named.values.distinct().size < NAMED

    /** Whether [queue] still tells of these: until the count was over, or the last name where none is counted. */
    fun waits(queue: List<HomeNotice>): Boolean = rest?.let { it in queue } ?: named.values.any { it in queue }
}

/**
 * [this] with [added] in its place: at the end, but a lost list, dropped changes and a full phone go ahead of the named
 * messages, the count of removed items with them, that are not showing yet, that is all but the first.
 */
private fun List<HomeNotice>.withNew(added: HomeNotice): List<HomeNotice> {
    val goesAhead =
        added.notice.let {
            it == OpenListNotice.ListGone || it == OpenListNotice.OutOfStorage || it is OpenListNotice.ChangesDropped
        }
    val named = indices.drop(1).firstOrNull { this[it].notice is OpenListNotice.Named }
    val at = named.takeIf { goesAhead } ?: size
    return take(at) + added + drop(at)
}

/**
 * The names of the lists and items shown on this phone since the app started, by their ids (M2-266): a denial carries
 * no name, and a removed item is gone from its list before the denial of its change comes. Read on the main thread,
 * written where the list is read. Not cleared at sign-out: a denial is of a list the next user has opened, and that
 * reading writes its names anew.
 */
internal class SeenNames {
    private val lists = ConcurrentHashMap<String, String>()
    private val items = ConcurrentHashMap<Pair<String, String>, String>()

    fun see(read: OpenList) {
        if (read !is OpenList.Open) return
        lists[read.list.id] = read.list.name
        read.items.forEach { items[read.list.id to it.id] = it.name }
    }

    /** What the home says of a tap that found [listId] full: the message of the add sheet, by name if known. */
    fun listFull(listId: String): OpenListNotice =
        lists[listId]?.let(OpenListNotice::NamedListFull) ?: OpenListNotice.ListFull

    /** What the home says of [denial], a removed item or a full list: by name, or without if one is not known. */
    fun notice(denial: ItemDenial): OpenListNotice {
        val list = lists[denial.listId]
        if (denial.kind == DeniedWrite.ListFull) {
            return list?.let { OpenListNotice.ItemsNotAddedTo(1, it) } ?: OpenListNotice.ItemsNotAdded(1)
        }
        val item = denial.itemId?.let { items[denial.listId to it] }
        return if (list != null && item != null) {
            OpenListNotice.ItemRemovedFrom(item, list)
        } else {
            OpenListNotice.ItemRemoved
        }
    }
}

/**
 * The losses that the open list's message tells of: a removed item and a full list without names. [of] gives the home
 * their form with names, one each, should the list be left before it is over (M2-266), and what to run when it is over
 * (M2-213.4). A message cut off by another one or by another open is not: the next start tells of its changes. Only a
 * refused Undo or Redo (M3-26) and a full phone (M2-375) wait for the message before them, and come again after one
 * that cut them off ([over]), as nothing tells of them later.
 */
internal class ForHome {
    private var here: OpenListNotice? = null
    private var kept = emptyList<HomeNotice>()
    private var waiting = emptyList<HomeNotice>()

    /** The items not added that no message has told of to its end: another message may cut their count off. */
    private var full = emptyList<HomeNotice>()

    /** How many items are not added once the one of [denial] is with those still to be told, each once. */
    fun notAdded(denial: ItemDenial): Int = (full.map { it.denial?.itemId } + denial.itemId).distinct().size

    /** A list is opened: what was not told of on the one before is not counted on this one. */
    fun opened() {
        full = emptyList()
    }

    /** Shows [here] in [shown], the open list's message, and keeps [home], what the home would say of [denial]. */
    fun say(
        shown: MutableStateFlow<OpenListNotice?>,
        here: OpenListNotice,
        home: OpenListNotice,
        denial: ItemDenial,
    ) {
        val now = shown.value
        val more = now == here || (now is OpenListNotice.Counted && now.javaClass == here.javaClass)
        val told = HomeNotice(home, denial, denial.onShown)
        if (now == null || now != this.here) {
            waiting = emptyList()
        } else if (here.toldOnlyNow() && !more) {
            waiting.firstOrNull { it.notice == here }?.join(denial.onShown) ?: run { waiting += told }
            return
        } else if (now.toldOnlyNow() && !more) {
            waiting = listOf(kept.reduce { one, same -> one.apply { join(same.onOver) } }) + waiting
        }
        kept =
            if (here is OpenListNotice.ItemsNotAdded) {
                full = full + told
                full
            } else {
                (if (more) kept else emptyList()) + told
            }
        this.here = here
        shown.value = here
    }

    /** Shows [told] unless a loss shows: the home is never to tell of it, nor again of an older one like it. */
    fun sayUnkept(
        shown: MutableStateFlow<OpenListNotice?>,
        told: OpenListNotice,
    ) {
        if (shown.value.let { it != null && it !is OpenListNotice.Here }) return
        here = null
        kept = emptyList()
        waiting = emptyList()
        shown.value = told
    }

    /** What [left], the message as the open list was left, told of, and what waits; nothing for one of no loss. */
    fun of(left: OpenListNotice?): List<HomeNotice> = if (left == here) kept + waiting else emptyList()

    /** The open list's message [told] is over: what goes with it runs, and [shown] is the one that waited longest. */
    fun over(
        told: OpenListNotice?,
        shown: MutableStateFlow<OpenListNotice?>,
    ) {
        if (told != here) return
        kept.forEach { it.onOver() }
        if (told is OpenListNotice.ItemsNotAdded) opened()
        val first = waiting.firstOrNull() ?: return
        here = first.notice
        kept = listOf(first)
        waiting = waiting.drop(1)
        shown.value = here
    }
}
