package dk.bjarkebjarke.tally.testing

import dk.bjarkebjarke.tally.domain.list.LastOpenedStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

/** The last-opened times and the pins (M2-197) in memory (M2-26); [steps] gets "clearLastOpened". */
class FakeLastOpenedStore(
    initial: Map<String, Long> = emptyMap(),
    var writeFails: Boolean = false,
    var deleteFails: Boolean = false,
    val steps: MutableList<String> = mutableListOf(),
) : LastOpenedStore {
    private val flow = MutableStateFlow(initial)
    var times: Map<String, Long> by flow::value
    private val pinFlow = MutableStateFlow(emptySet<String>())
    var pins: Set<String> by pinFlow::value

    override fun pinned(): Flow<Set<String>> = pinFlow

    override suspend fun setPinned(
        listId: String,
        pinned: Boolean,
    ): Boolean {
        if (!writeFails) pins = if (pinned) pins + listId else pins - listId
        return !writeFails
    }

    override suspend fun all() = times

    override fun times(): Flow<Map<String, Long>> = flow

    override suspend fun save(
        listId: String,
        atMs: Long,
    ): Boolean {
        if (!writeFails) times = times + (listId to atMs)
        return !writeFails
    }

    override suspend fun retain(visible: Set<String>): Boolean {
        if (!writeFails) {
            times = times.filterKeys { it in visible }
            pins = pins.filterTo(mutableSetOf()) { it in visible }
        }
        return !writeFails
    }

    override suspend fun clear(): Boolean {
        steps += "clearLastOpened"
        if (!deleteFails) {
            times = emptyMap()
            pins = emptySet()
        }
        return !deleteFails
    }
}
