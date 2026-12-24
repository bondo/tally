package dk.bjarkebjarke.tally.openlist

import dk.bjarkebjarke.tally.domain.household.CurrentMembership
import dk.bjarkebjarke.tally.domain.list.DeniedWrite
import dk.bjarkebjarke.tally.domain.list.ItemDenial
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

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
 * that is not open. One per kind however many changes were lost, in the order they came, with the dropped changes
 * counted (SYNC-02.6).
 */
internal class LostElsewhere {
    private val waiting = MutableStateFlow<List<HomeNotice>>(emptyList())

    /** The message to show now; null for none. */
    val first: Flow<HomeNotice?> = waiting.map { it.firstOrNull() }

    /**
     * The lists whose loss needs no message (any more). A change needs the list open, so a loss after the next
     * [opened] is a new one, also for the next user.
     */
    private val known = mutableSetOf<String>()

    fun opened(listId: String) {
        known -= listId
    }

    /** The list [listId] is lost: said once, however many of its unsent changes are denied after it. */
    fun lost(listId: String) {
        if (known.add(listId)) tell(OpenListNotice.ListGone)
    }

    /** The user deletes the list [listId] here: its loss is not told of, but other late denials are (#920). */
    fun deletedHere(listId: String) {
        known += listId
    }

    fun denied(denial: ItemDenial) {
        when (denial.kind) {
            DeniedWrite.ItemRemoved -> tell(OpenListNotice.ItemRemoved)
            DeniedWrite.ListFull -> tell(OpenListNotice.ListFull)
            DeniedWrite.AccessLost -> lost(denial.listId)
            DeniedWrite.Rejected -> tell(OpenListNotice.ChangesDropped(1))
            else -> Unit // benign, stale and the rest show nothing (SYNC-02)
        }
    }

    fun tell(notice: OpenListNotice) =
        waiting.update { now ->
            val same = now.firstOrNull { it.notice::class == notice::class }
            val counted = (same?.notice as? OpenListNotice.ChangesDropped)?.count
            when {
                same == null -> now + entry(notice)
                notice !is OpenListNotice.ChangesDropped || counted == null -> now
                else -> now.map { if (it == same) entry(notice.copy(count = counted + notice.count)) else it }
            }
        }

    /** SYNC-02.7: changes an earlier process left were refused, found once per sign-in; [over]: once told. */
    fun lostAfterRestart(over: () -> Unit) = waiting.update { it + entry(OpenListNotice.ChangesLost, over) }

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
