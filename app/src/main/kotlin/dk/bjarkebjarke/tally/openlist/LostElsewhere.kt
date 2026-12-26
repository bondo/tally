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
 * A message the home shows ([OpenListViewModel.homeNotice]); [onOver] once it was shown to its end: one cut off by
 * leaving the home is shown again. Two are equal only when they are the same one, so an equal text is shown again.
 */
class HomeNotice(
    val notice: OpenListNotice,
    over: () -> Unit,
) {
    private val overs = mutableListOf(over)

    val onOver: () -> Unit = { overs.forEach { it() } }

    /** Another loss is told of by this message: [over] runs with its own. */
    internal fun join(over: () -> Unit) = overs.plusAssign(over)
}

/**
 * The SYNC-02 messages that wait for the home (#964, M2-128): the open list is gone, or a change was lost on a list
 * that is not open. In the order they came: one per kind however many changes were lost, with the dropped changes
 * counted (SYNC-02.6), and one per name where [names] has it (M2-266). A lost list and dropped changes do not wait
 * behind the named ones. What the record on the phone keeps of a loss goes with its message ([ItemDenial.onShown]):
 * forgotten once that was shown to its end, and not when a sign-out cuts it off (M2-213.4). On the main thread only.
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

    /** The lists the user deleted here and has not opened since. */
    private val deletedHere = mutableSetOf<String>()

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

    /** The user deletes the list [listId] here: its loss is not told of, but other late denials are (#920). */
    fun deletedHere(listId: String) {
        known[listId] = false
        deletedHere += listId
    }

    /** The user deleted the list [listId] here: what is denied of it is the home's, also while it is still leaving. */
    fun isDeletedHere(listId: String): Boolean = listId in deletedHere

    fun denied(denial: ItemDenial) {
        when (denial.kind) {
            DeniedWrite.ItemRemoved, DeniedWrite.ListFull -> tell(names.notice(denial), denial.onShown)
            DeniedWrite.AccessLost -> lost(denial.listId, denial.onShown)
            DeniedWrite.Rejected -> tell(OpenListNotice.ChangesDropped(1), denial.onShown)
            DeniedWrite.Stale -> denial.step?.let { tell(OpenListNotice.NotStepped(it), denial.onShown) }
            else -> Unit // benign and the rest show nothing (SYNC-02)
        }
    }

    /** [notice] waits its turn, or joins the one that says it already; [onShown] once that was shown to its end. */
    fun tell(
        notice: OpenListNotice,
        onShown: () -> Unit,
    ) {
        // Equal ones say the same, also two items of one name; the dropped changes are one, counted
        val same =
            waiting.value.firstOrNull {
                it.notice == notice ||
                    (notice is OpenListNotice.ChangesDropped && it.notice is OpenListNotice.ChangesDropped)
            }
        if (same == null) return waiting.update { it.withNew(entry(notice, onShown)) }
        if (notice !is OpenListNotice.ChangesDropped || same.notice !is OpenListNotice.ChangesDropped) {
            return same.join(onShown)
        }
        val more = entry(notice.copy(count = same.notice.count + notice.count), same.onOver).also { it.join(onShown) }
        waiting.update { now -> now.map { if (it == same) more else it } }
    }

    /** The message of [lostAfterRestart] while it waits, whatever its turn: the open list shows it too. */
    val overRestart: Flow<HomeNotice?> = waiting.map { it.ofRestart() }

    /** SYNC-02.7: changes an earlier process left were refused; found again until told, but said once. [over]: told. */
    fun lostAfterRestart(over: () -> Unit) =
        waiting.update { if (it.ofRestart() == null) it + entry(OpenListNotice.ChangesLost, over) else it }

    private fun List<HomeNotice>.ofRestart() = firstOrNull { it.notice == OpenListNotice.ChangesLost }

    private fun entry(
        notice: OpenListNotice,
        over: () -> Unit,
    ): HomeNotice {
        lateinit var told: HomeNotice
        told =
            HomeNotice(notice) {
                waiting.update { it - told }
                over()
            }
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
 * [this] with [added] in its place: at the end, but a lost list and dropped changes go ahead of the named messages that
 * are not showing yet, that is all but the first.
 */
private fun List<HomeNotice>.withNew(added: HomeNotice): List<HomeNotice> {
    val goesAhead = added.notice == OpenListNotice.ListGone || added.notice is OpenListNotice.ChangesDropped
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

    /** What the home says of [denial], a removed item or a full list: by name, or without if one is not known. */
    fun notice(denial: ItemDenial): OpenListNotice {
        val list = lists[denial.listId]
        if (denial.kind == DeniedWrite.ListFull) {
            return list?.let(OpenListNotice::NamedListFull) ?: OpenListNotice.ListFull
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
 * refused Undo or Redo waits for the message before it, and comes again after one that cut it off ([over]), as nothing
 * tells of it later (M3-26).
 */
internal class ForHome {
    private var here: OpenListNotice? = null
    private var kept = emptyList<HomeNotice>()
    private var waiting = emptyList<HomeNotice>()

    /** Shows [here] in [shown], the open list's message, and keeps [home], what the home would say of it. */
    fun say(
        shown: MutableStateFlow<OpenListNotice?>,
        here: OpenListNotice,
        home: OpenListNotice,
        onShown: () -> Unit = {},
    ) {
        val now = shown.value
        val more = now == here || (now is OpenListNotice.ChangesDropped && here is OpenListNotice.ChangesDropped)
        val told = HomeNotice(home, onShown)
        if (now == null || now != this.here) {
            waiting = emptyList()
        } else if (here is OpenListNotice.NotStepped && !more) {
            waiting.firstOrNull { it.notice == here }?.join(onShown) ?: run { waiting += told }
            return
        } else if (now is OpenListNotice.NotStepped && !more) {
            waiting = listOf(kept.reduce { one, same -> one.apply { join(same.onOver) } }) + waiting
        }
        kept = (if (more) kept else emptyList()) + told
        this.here = here
        shown.value = here
    }

    /** What [left], the message as the open list was left, told of, and what waits; nothing for one of no loss. */
    fun of(left: OpenListNotice?): List<HomeNotice> = if (left == here) kept + waiting else emptyList()

    /** The open list's message [told] is over: what goes with it runs, and [shown] is the one that waited longest. */
    fun over(
        told: OpenListNotice?,
        shown: MutableStateFlow<OpenListNotice?>,
    ) {
        if (told != here) return
        val left = waiting
        kept.forEach { it.onOver() }
        val first = left.firstOrNull() ?: return
        say(shown, first.notice, first.notice, first.onOver)
        waiting = left.drop(1)
    }
}
