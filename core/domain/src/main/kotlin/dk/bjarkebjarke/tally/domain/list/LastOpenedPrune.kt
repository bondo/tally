package dk.bjarkebjarke.tally.domain.list

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

interface ServerListIds {
    fun ids(): Flow<Set<String>>
}

data class ListsAnswer(
    val ids: Set<String>,
    val fromCache: Boolean,
    val pendingWrites: Boolean,
)

fun serverListIds(
    own: ListsAnswer?,
    shared: ListsAnswer?,
): Set<String>? = own?.ids?.plus(shared?.ids.orEmpty())

class LastOpenedPrune(
    private val lists: ServerListIds,
    private val store: LastOpenedStore,
) {
    suspend fun run() {
        store.retain(store.all().keys + lists.ids().first()) // stub: drops nothing
    }
}
