package dk.bjarkebjarke.tally.start

import dk.bjarkebjarke.tally.domain.list.LastOpenedPrune
import dk.bjarkebjarke.tally.domain.list.LostAfterRestart
import dk.bjarkebjarke.tally.domain.list.QueuedRecord
import dk.bjarkebjarke.tally.testing.FakeLastOpenedStore
import dk.bjarkebjarke.tally.testing.FakeQueuedChangeStore
import dk.bjarkebjarke.tally.testing.FakeServerCopy
import dk.bjarkebjarke.tally.testing.FakeServerListIds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher

/** For the start's tests that are not about the times: nothing to prune, and done at once. */
internal fun noPrune() = LastOpenedPrune(FakeServerListIds().apply { answer = emptySet() }, FakeLastOpenedStore())

/** For the tests that are not about it: nothing left by an earlier process (M2-213), and done at once. */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun noneLost() =
    LostAfterRestart(QueuedRecord(FakeQueuedChangeStore(), TestScope(UnconfinedTestDispatcher())), FakeServerCopy())
