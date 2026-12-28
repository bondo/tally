package dk.bjarkebjarke.tally.openlist

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dk.bjarkebjarke.tally.ApplicationScope
import dk.bjarkebjarke.tally.domain.connectivity.ConnectionResult
import dk.bjarkebjarke.tally.domain.connectivity.Connectivity
import dk.bjarkebjarke.tally.domain.connectivity.whenOnline
import dk.bjarkebjarke.tally.domain.list.ListDeletion
import dk.bjarkebjarke.tally.domain.list.Lists
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/** What the delete-list confirmation names (LIST-04; wireframe 11): the list's name and its number of items. */
data class DeleteAsk(
    val name: String,
    val itemCount: Int,
)

/**
 * What came of the delete of a shared list. [NeedsConnection] and [Kept]: the list is still there; of [Kept] the
 * list's own messages tell (SYNC-02.6).
 */
enum class DeleteEnd { Deleted, NeedsConnection, Kept }

/** The delete of the shared list [listId] ended, for its screen to act on once. No two are equal. */
class DeleteEnded(
    val listId: String,
    val end: DeleteEnd,
)

/**
 * The delete-list confirmation's state (LIST-04); null while closed. Confirm runs the delete in the application
 * scope, as the pass must outlive the screen that left. A private list's flag is queued at once, also offline (M2.md
 * L4); a shared list's needs a connection (LIST-04.3), so its screen waits for [ended]. That can take a minute on a
 * connection that hangs: the list can be left meanwhile ([endedAway]), and a second delete of it waits for the first.
 */
@HiltViewModel
class DeleteListViewModel
    @Inject
    constructor(
        private val lists: Lists,
        private val connectivity: Connectivity,
        @ApplicationScope private val scope: CoroutineScope,
    ) : ViewModel() {
        private var listId: String? = null
        private val state = MutableStateFlow<DeleteAsk?>(null)
        val uiState: StateFlow<DeleteAsk?> = state

        /** The delete whose end the open screen waits for; none once its list was left. */
        private var awaited: DeleteAwaited? = null
        private val end = MutableStateFlow<DeleteEnded?>(null)

        /** What came of the last delete of a shared list, until [endShown]; null for none. */
        val ended: StateFlow<DeleteEnded?> = end

        private val away = MutableStateFlow<List<DeleteEnded>>(emptyList())

        /**
         * The shared lists left while their delete was sent that are still there, until [takeAway]: the home says so
         * (M2-330.1.1).
         */
        val endedAway: StateFlow<List<DeleteEnded>> = away

        /** Asks about [listId], named [name] with [itemCount] items; a draft for another list is dropped. */
        fun open(
            listId: String,
            name: String,
            itemCount: Int,
        ) {
            this.listId = listId
            state.value = DeleteAsk(name, itemCount)
        }

        /** Whether the confirmation, if any, is for the list [id]. */
        fun isFor(id: String): Boolean = listId == id

        /** The screen leaves the list [id]: whether its delete still ran, whose end is then for [endedAway]. */
        fun left(id: String): Boolean = (awaited?.listId == id).also { if (it) awaited = null }

        /** The list [id] closed: its dialog goes with it, and what comes of its delete; another list's stays. */
        fun closed(id: String) {
            if (isFor(id)) cancel()
            left(id)
            if (end.value?.listId == id) end.value = null
        }

        /** Cancel changes nothing (LIST-04.2). */
        fun cancel() {
            state.value = null
        }

        /**
         * Deletes the list (LIST-04.1) and closes; nothing happens while closed. [shared], as the list is now: it needs
         * a connection (LIST-04.3).
         */
        fun confirm(shared: Boolean) {
            val id = listId ?: return
            if (state.value == null) return
            state.value = null
            when {
                !shared -> scope.launch { lists.delete(id) }
                awaited?.listId != id -> deleteShared(DeleteAwaited(id))
            }
        }

        private fun deleteShared(delete: DeleteAwaited) {
            awaited = delete
            end.value = null
            viewModelScope.launch {
                val result = connectivity.whenOnline { scope.async { lists.delete(delete.listId) }.await() }
                val came =
                    when ((result as? ConnectionResult.Done)?.value) {
                        null, ListDeletion.NeedsConnection -> DeleteEnd.NeedsConnection
                        ListDeletion.Deleted, ListDeletion.Left -> DeleteEnd.Deleted
                        ListDeletion.ReadOnly, ListDeletion.Failed -> DeleteEnd.Kept
                    }
                val ended = DeleteEnded(delete.listId, came)
                if (awaited === delete) {
                    awaited = null
                    end.value = ended
                } else if (came != DeleteEnd.Deleted) {
                    away.update { it + ended }
                }
            }
        }

        /** The screen has acted on [shown]; a newer end stays. */
        fun endShown(shown: DeleteEnded) {
            end.compareAndSet(shown, null)
        }

        /** Takes [ended] out of [endedAway], for the home to act on; false when that was done before. */
        fun takeAway(ended: DeleteEnded): Boolean {
            val waits = ended in away.value
            away.update { it - ended }
            return waits
        }
    }

/** One delete of the shared list [listId]; two of one list are not the same. */
private class DeleteAwaited(
    val listId: String,
)
