package dk.bjarkebjarke.tally.start

import dk.bjarkebjarke.tally.domain.list.LastOpenedPrune
import dk.bjarkebjarke.tally.testing.FakeLastOpenedStore
import dk.bjarkebjarke.tally.testing.FakeServerListIds

/** For the start's tests that are not about the times: nothing to prune, and done at once. */
internal fun noPrune() = LastOpenedPrune(FakeServerListIds().apply { answer = emptySet() }, FakeLastOpenedStore())
