package dk.bjarkebjarke.tally.domain.list

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.firstOrNull

/** The ids of the lists the user can see, as the server has them (M2-175). */
interface ServerListIds {
    /**
     * Every visible list's id, only once the server has answered for all of them ([serverListIds]): offline, after a
     * refused read and signed out it says nothing: it stays silent, or ends once none of its reads can answer.
     */
    fun ids(): Flow<Set<String>>
}

/** One of the overview's two queries as the phone has it: its lists' ids and whether the server has confirmed them. */
data class ListsAnswer(
    val ids: Set<String>,
    val fromCache: Boolean,
    val pendingWrites: Boolean,
)

/**
 * The ids of both queries (the user's [own] lists and the household's [shared] ones), or null while either is not the
 * server's word: unanswered or refused (null), from the phone's cache, or with a pending write. A list missing from
 * such an answer may only not be loaded.
 */
fun serverListIds(
    own: ListsAnswer?,
    shared: ListsAnswer?,
): Set<String>? {
    val answers = listOfNotNull(own, shared).filterNot { it.fromCache || it.pendingWrites }
    return if (answers.size == 2) answers[0].ids + answers[1].ids else null
}

/** M2.md L18 (M2-175): the last-opened times are pruned to the visible lists. */
class LastOpenedPrune(
    private val lists: ServerListIds,
    private val store: LastOpenedStore,
) {
    /**
     * [LastOpenedStore.retain] of the first ids the server gives, then done; waits for them until [ServerListIds.ids]
     * ends, and drops nothing without them. A write that fails leaves the times for the next start.
     */
    suspend fun run() {
        lists.ids().firstOrNull()?.let { store.retain(it) }
    }
}
