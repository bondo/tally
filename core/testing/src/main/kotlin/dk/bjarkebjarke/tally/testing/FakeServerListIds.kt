package dk.bjarkebjarke.tally.testing

import dk.bjarkebjarke.tally.domain.list.ServerListIds
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull

/** [ServerListIds] that says nothing until the test sets [answer], as a phone offline. */
class FakeServerListIds : ServerListIds {
    private val flow = MutableStateFlow<Set<String>?>(null)
    var answer: Set<String>? by flow::value

    /** How many collections are waiting for, or have had, an answer now. */
    val collecting: Int get() = flow.subscriptionCount.value

    override fun ids(): Flow<Set<String>> = flow.filterNotNull()
}
