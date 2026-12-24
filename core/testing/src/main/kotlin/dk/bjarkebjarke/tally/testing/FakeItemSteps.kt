package dk.bjarkebjarke.tally.testing

import dk.bjarkebjarke.tally.domain.list.ItemStep
import dk.bjarkebjarke.tally.domain.list.ItemSteps
import dk.bjarkebjarke.tally.domain.list.OpenHistories

/** [ItemSteps] of [FakeItems], which does nothing yet. */
class FakeItemSteps internal constructor() : ItemSteps {
    private val histories = OpenHistories()

    override suspend fun undo(listId: String): ItemStep = ItemStep.Nothing

    override suspend fun redo(listId: String): ItemStep = ItemStep.Nothing

    override fun offered(listId: String) = histories.offered(listId)

    override fun close(listId: String) = histories.end(listId)
}
