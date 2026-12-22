package dk.bjarkebjarke.tally.openlist

import dk.bjarkebjarke.tally.domain.household.CurrentMembership
import dk.bjarkebjarke.tally.domain.list.DeniedWrite
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/** A message the home shows ([OpenListViewModel.homeNotice]); [onOver] once it was shown. */
class HomeNotice(
    val notice: OpenListNotice,
    val onOver: () -> Unit,
)

/**
 * The SYNC-02 messages of changes lost on a list that is not open (#964, M2-128), waiting for the home: one per kind
 * however many changes were lost, in the order they came, with the dropped changes counted (SYNC-02.6).
 */
internal class LostElsewhere {
    private val waiting = MutableStateFlow<List<OpenListNotice>>(emptyList())
    val notices: StateFlow<List<OpenListNotice>> = waiting.asStateFlow()

    fun denied(kind: DeniedWrite) {
        val notice =
            when (kind) {
                DeniedWrite.ItemRemoved -> OpenListNotice.ItemRemoved
                DeniedWrite.ListFull -> OpenListNotice.ListFull
                DeniedWrite.AccessLost -> OpenListNotice.ListGone
                DeniedWrite.Rejected -> OpenListNotice.ChangesDropped(1)
                else -> return // benign, stale and the rest show nothing (SYNC-02)
            }
        waiting.update { now ->
            val dropped = now.filterIsInstance<OpenListNotice.ChangesDropped>().firstOrNull()
            when {
                notice in now && dropped != notice -> now
                notice !is OpenListNotice.ChangesDropped || dropped == null -> now + notice
                else -> now.map { if (it == dropped) dropped.copy(count = dropped.count + 1) else it }
            }
        }
    }

    /** [notice] was shown to its end. */
    fun over(notice: OpenListNotice) = waiting.update { it - notice }

    /** The next user is not told of this one's changes: signed out, none waits. [me] is read only while one does. */
    @OptIn(ExperimentalCoroutinesApi::class)
    suspend fun clearAtSignOut(me: CurrentMembership) =
        waiting
            .map { it.isNotEmpty() }
            .distinctUntilChanged()
            .flatMapLatest { if (it) me.current() else emptyFlow() }
            .collect { if (it == null) waiting.value = emptyList() }
}
