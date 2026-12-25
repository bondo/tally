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
    val onOver: () -> Unit,
)

/**
 * The SYNC-02 messages that wait for the home (#964, M2-128): the open list is gone, or a change was lost on a list
 * that is not open. In the order they came: one per kind however many changes were lost, with the dropped changes
 * counted (SYNC-02.6), and one per name where [names] has it (M2-266). A lost list and dropped changes do not wait
 * behind the named ones.
 */
internal class LostElsewhere(
    private val names: SeenNames,
) {
    private val waiting = MutableStateFlow<List<HomeNotice>>(emptyList())

    /** The message to show now; null for none. */
    val first: Flow<HomeNotice?> = waiting.map { it.firstOrNull() }

    /**
     * The lists whose loss needs no message (any more). A change needs the list open, so a loss after the next
     * [opened] is a new one, also for the next user.
     */
    private val known = mutableSetOf<String>()

    /** The lists the user deleted here and has not opened since. */
    private val deletedHere = mutableSetOf<String>()

    fun opened(listId: String) {
        known -= listId
        deletedHere -= listId
    }

    /** The list [listId] is lost: said once, however many of its unsent changes are denied after it. */
    fun lost(listId: String) {
        if (known.add(listId)) tell(OpenListNotice.ListGone)
    }

    /** The user deletes the list [listId] here: its loss is not told of, but other late denials are (#920). */
    fun deletedHere(listId: String) {
        known += listId
        deletedHere += listId
    }

    /** [denial] is of the user's own delete of a list, which can still be leaving the screen (M2-324). */
    fun isOfDelete(denial: ItemDenial): Boolean =
        denial.itemId == null && denial.kind == DeniedWrite.Rejected && denial.listId in deletedHere

    fun denied(denial: ItemDenial) {
        when (denial.kind) {
            DeniedWrite.ItemRemoved, DeniedWrite.ListFull -> tell(names.notice(denial))
            DeniedWrite.AccessLost -> lost(denial.listId)
            DeniedWrite.Rejected -> tell(OpenListNotice.ChangesDropped(1))
            else -> Unit // benign, stale and the rest show nothing (SYNC-02)
        }
    }

    fun tell(notice: OpenListNotice) =
        waiting.update { now ->
            // Equal ones say the same, also two items of one name; the dropped changes are one, counted
            val same =
                now.firstOrNull {
                    it.notice == notice ||
                        (notice is OpenListNotice.ChangesDropped && it.notice is OpenListNotice.ChangesDropped)
                }
            val counted = (same?.notice as? OpenListNotice.ChangesDropped)?.count
            when {
                same == null -> now.withNew(entry(notice))
                notice !is OpenListNotice.ChangesDropped || counted == null -> now
                else -> now.map { if (it == same) entry(notice.copy(count = counted + notice.count)) else it }
            }
        }

    /** The message of [lostAfterRestart] while it waits, whatever its turn: the open list shows it too. */
    val overRestart: Flow<HomeNotice?> = waiting.map { it.ofRestart() }

    /** SYNC-02.7: changes an earlier process left were refused; found again until told, but said once. [over]: told. */
    fun lostAfterRestart(over: () -> Unit) =
        waiting.update { if (it.ofRestart() == null) it + entry(OpenListNotice.ChangesLost, over) else it }

    private fun List<HomeNotice>.ofRestart() = firstOrNull { it.notice == OpenListNotice.ChangesLost }

    private fun entry(
        notice: OpenListNotice,
        over: () -> Unit = {},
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
            .collect { if (it == null) waiting.value = emptyList() }
}

/**
 * [this] with [added] in its place: at the end, but a lost list and dropped changes go ahead of the named messages that
 * are not showing yet, that is all but the first.
 */
private fun List<HomeNotice>.withNew(added: HomeNotice): List<HomeNotice> {
    val goesAhead = added.notice == OpenListNotice.ListGone || added.notice is OpenListNotice.ChangesDropped
    val named =
        indices.drop(1).firstOrNull {
            val waiting = this[it].notice
            waiting is OpenListNotice.ItemRemovedFrom || waiting is OpenListNotice.NamedListFull
        }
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
 * The open list says a removed item or a full list without names; [of] gives the home their form with names, of all
 * those shown as the one message, should the list be left before it is over (M2-266).
 */
internal class ForHome {
    private var kept = emptyList<OpenListNotice>()

    /** Shows [here] in [shown], the open list's message, and keeps [home], what the home would say of it. */
    fun say(
        shown: MutableStateFlow<OpenListNotice?>,
        here: OpenListNotice,
        home: OpenListNotice,
    ) {
        kept = if (shown.value == here) kept + home else listOf(home)
        shown.value = here
    }

    /** What the home says of [left], the open list's message not over when the list was left. */
    fun of(left: OpenListNotice): List<OpenListNotice> =
        if (left == OpenListNotice.ItemRemoved || left == OpenListNotice.ListFull) kept else listOf(left)
}
