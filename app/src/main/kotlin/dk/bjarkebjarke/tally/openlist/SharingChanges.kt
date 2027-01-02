package dk.bjarkebjarke.tally.openlist

import dk.bjarkebjarke.tally.ApplicationScope
import dk.bjarkebjarke.tally.domain.list.ListSharing
import dk.bjarkebjarke.tally.domain.list.Lists
import dk.bjarkebjarke.tally.domain.list.Sharing
import dk.bjarkebjarke.tally.domain.session.SessionState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

/** The change [kind] of the list [listId] failed. No two are equal. */
class SharingFailed(
    val listId: String,
    val kind: ShareKind,
) {
    /** Whether the change was made after all, its answer lost: its list, as it is [now], is as asked (#1885). */
    fun wasMade(now: Sharing?): Boolean =
        when (kind) {
            ShareKind.Share -> now is Sharing.Shared
            ShareKind.Stop -> now == Sharing.Private
        }
}

/** The number of each list's change [onTheirWay], one of a list at a time, and those that [failed], till told of. */
data class SharingState(
    val onTheirWay: Map<String, Int> = emptyMap(),
    val failed: List<SharingFailed> = emptyList(),
)

/**
 * The changes of who a list is shared with (VIS-02, VIS-04) that are sent, and those that failed (M2-335.1). One for
 * the app: a change is not queued on the phone (M2-333), so it runs in the application scope and outlives an activity
 * that finishes, and the next activity must know of it. Nothing of it is known after a sign-out.
 */
@Singleton
class SharingChanges
    @Inject
    constructor(
        private val lists: Lists,
        session: SessionState,
        @ApplicationScope private val scope: CoroutineScope,
    ) {
        private val sent = AtomicInteger()
        private val now = MutableStateFlow(SharingState())
        val state: StateFlow<SharingState> = now

        init {
            // An answer that comes later finds its change gone, and one that never comes holds up nothing.
            scope.launch { session.signedIn().collect { if (!it) now.value = SharingState() } }
        }

        /** Sends the change to the list [id], unless one of it is on its way; an earlier one that failed is over. */
        fun send(
            id: String,
            kind: ShareKind,
        ) {
            val change = sent.incrementAndGet()
            val before =
                now.getAndUpdate { state ->
                    if (id in state.onTheirWay) return@getAndUpdate state
                    SharingState(state.onTheirWay + (id to change), state.failed.filterNot { it.listId == id })
                }
            if (id in before.onTheirWay) return
            scope.launch {
                val came = if (kind == ShareKind.Share) lists.share(id) else lists.stopSharing(id)
                val failed = if (came.isTold()) listOf(SharingFailed(id, kind)) else emptyList()
                now.update { state ->
                    if (state.onTheirWay[id] != change) return@update state
                    SharingState(state.onTheirWay - id, state.failed + failed)
                }
            }
        }

        /** The user has been told of [failure]. */
        fun told(failure: SharingFailed) = now.update { it.copy(failed = it.failed - failure) }
    }

/** Whether this is told as failed. NoRoom is not: the denials tell of it, as of all a full phone refused (M2-372.1). */
private fun ListSharing.isTold(): Boolean =
    when (this) {
        ListSharing.Done, ListSharing.NoRoom -> false
        ListSharing.NoHousehold, ListSharing.ReadOnly, ListSharing.Failed -> true
    }
