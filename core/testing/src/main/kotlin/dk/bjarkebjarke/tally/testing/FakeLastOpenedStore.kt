package dk.bjarkebjarke.tally.testing

import dk.bjarkebjarke.tally.domain.list.LastOpenedStore

/** The last-opened times in memory (M2-26); [steps] gets "clearLastOpened". */
class FakeLastOpenedStore(
    initial: Map<String, Long> = emptyMap(),
    var writeFails: Boolean = false,
    var deleteFails: Boolean = false,
    val steps: MutableList<String> = mutableListOf(),
) : LastOpenedStore {
    var times: Map<String, Long> = initial

    override suspend fun all() = times

    override suspend fun save(
        listId: String,
        atMs: Long,
    ): Boolean {
        if (!writeFails) times = times + (listId to atMs)
        return !writeFails
    }

    override suspend fun retain(visible: Set<String>): Boolean {
        if (!writeFails) times = times.filterKeys { it in visible }
        return !writeFails
    }

    override suspend fun clear(): Boolean {
        steps += "clearLastOpened"
        if (!deleteFails) times = emptyMap()
        return !deleteFails
    }
}
