package dk.bjarkebjarke.tally.data.list

import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.list.ItemStep
import dk.bjarkebjarke.tally.domain.list.ItemSteps

/** A stub for the failing tests (M3-04.4). */
internal class FirestoreItemSteps(
    private val session: FirestoreSession,
) : ItemSteps {
    override suspend fun undo(listId: String): ItemStep = ItemStep.Nothing

    override suspend fun redo(listId: String): ItemStep = ItemStep.Nothing

    override fun offered(listId: String) = session.histories.offered(listId)

    override fun close(listId: String) = session.histories.end(listId)
}
